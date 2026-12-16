// Android only: what the Java side of the app reads from the game. The frame
// rate counter is an Android view drawn above the game's surface by the
// system, so that showing it costs the game nothing; it gets its number here.
// The on-screen touch controls are an SDL virtual gamepad that the app sets
// from its touch overlay; the SDK's input driver reads it like any pad.

#if defined(__ANDROID__)

#include <array>
#include <atomic>
#include <bit>
#include <charconv>
#include <cstdio>
#include <cstdint>
#include <filesystem>
#include <mutex>
#include <string>

#include <jni.h>
#include <sched.h>
#include <unistd.h>
#include <rex/logging.h>
#include <SDL3/SDL_gamepad.h>
#include <SDL3/SDL_init.h>
#include <SDL3/SDL_joystick.h>

namespace fnc_fps {
bool SwapCount(uint64_t& count);  // src/fnc_fps_overlay.cpp
}

namespace {

// The touch pad's buttons, in SDL_GamepadButton order up to the d-pad.
constexpr int kTouchButtons = SDL_GAMEPAD_BUTTON_DPAD_RIGHT + 1;

std::mutex touch_mutex;
SDL_Joystick* touch_pad = nullptr;

Sint16 StickAxis(jfloat value) {
  if (value >= 1.0f) {
    return SDL_JOYSTICK_AXIS_MAX;
  }
  if (value <= -1.0f) {
    return SDL_JOYSTICK_AXIS_MIN;
  }
  return static_cast<Sint16>(value * SDL_JOYSTICK_AXIS_MAX);
}

// A virtual trigger rests at the axis minimum and is fully pressed at the
// maximum.
Sint16 TriggerAxis(jfloat value) {
  return value > 0.0f ? SDL_JOYSTICK_AXIS_MAX : SDL_JOYSTICK_AXIS_MIN;
}

constexpr int kCpuMaskBits = 64;
constexpr char kCpuPath[] = "/sys/devices/system/cpu";
std::atomic<pid_t> sdl_thread_id{0};

// Rank every CPU using the same metric. A partial read must not make an
// unmeasured CPU look like a little core.
bool ReadCpuRatings(const char* attribute, std::array<int, kCpuMaskBits>& ratings) {
  namespace fs = std::filesystem;
  std::error_code error;
  for (fs::directory_iterator cpu(kCpuPath, error), end; !error && cpu != end;
       cpu.increment(error)) {
    std::string name = cpu->path().filename().string();
    if (!name.starts_with("cpu")) {
      continue;
    }
    int id;
    const auto [last, conversion] = std::from_chars(name.data() + 3, name.data() + name.size(), id);
    if (conversion != std::errc{} || last != name.data() + name.size()) {
      continue;
    }
    if (id < 0 || id >= kCpuMaskBits) {
      return false;
    }
    std::FILE* file = std::fopen((cpu->path() / attribute).c_str(), "r");
    if (!file) {
      return false;
    }
    int read = std::fscanf(file, "%d", &ratings[id]);
    std::fclose(file);
    if (read != 1 || ratings[id] <= 0) {
      return false;
    }
  }
  return !error;
}

uint64_t FastCpuMask(const char* attribute) {
  std::array<int, kCpuMaskBits> ratings{};
  if (!ReadCpuRatings(attribute, ratings)) {
    return 0;
  }
  int slowest = 0;
  for (int rating : ratings) {
    if (rating > 0 && (slowest == 0 || rating < slowest)) {
      slowest = rating;
    }
  }
  // Include all tiers above LITTLE, including both the middle and prime
  // cores on a 1+3+4 SoC. Do not pad out a 2+6 SoC's fast pair with LITTLE cores.
  uint64_t fast = 0;
  for (int cpu = 0; cpu < kCpuMaskBits; ++cpu) {
    if (ratings[cpu] > slowest) {
      fast |= uint64_t{1} << cpu;
    }
  }
  return fast;
}

}  // namespace

namespace fnc_android {
void RecordSdlThread() {
  // A native child can inherit the SDL thread's Linux name. Use the actual
  // game entry thread's TID rather than matching the first "SDLThread".
  sdl_thread_id.store(gettid(), std::memory_order_relaxed);
}
}  // namespace fnc_android

extern "C" JNIEXPORT jint JNICALL
Java_com_fightnight4_volvisionmods_FramePerformance_nativeSdlThreadId(JNIEnv*, jclass) {
  return sdl_thread_id.load(std::memory_order_relaxed);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_fightnight4_volvisionmods_FramePerformance_nativeFastCpuMask(JNIEnv*, jclass) {
  uint64_t fast = FastCpuMask("cpu_capacity");
  if (fast == 0) {
    // Some kernels don't publish distinct capacities. Use hardware maximums,
    // which are independent of the current power or thermal limits.
    fast = FastCpuMask("cpufreq/cpuinfo_max_freq");
  }
  return std::popcount(fast) >= 2 ? static_cast<jlong>(fast) : 0;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_fightnight4_volvisionmods_FramePerformance_nativeGetAffinity(JNIEnv*, jclass, jint tid) {
  cpu_set_t cpus;
  CPU_ZERO(&cpus);
  if (tid <= 0 || sched_getaffinity(tid, sizeof(cpus), &cpus) != 0) {
    return 0;
  }
  uint64_t mask = 0;
  for (int cpu = 0; cpu < kCpuMaskBits; ++cpu) {
    if (CPU_ISSET(cpu, &cpus)) {
      mask |= uint64_t{1} << cpu;
    }
  }
  return std::popcount(mask) == CPU_COUNT(&cpus) ? static_cast<jlong>(mask) : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_fightnight4_volvisionmods_FramePerformance_nativeSetAffinity(JNIEnv*, jclass, jint tid,
                                                                    jlong mask) {
  cpu_set_t cpus;
  CPU_ZERO(&cpus);
  for (int cpu = 0; cpu < kCpuMaskBits; ++cpu) {
    if (static_cast<uint64_t>(mask) & (uint64_t{1} << cpu)) {
      CPU_SET(cpu, &cpus);
    }
  }
  return tid > 0 && mask != 0 && sched_setaffinity(tid, sizeof(cpus), &cpus) == 0;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_fightnight4_volvisionmods_GameActivity_nativeSwapCount(JNIEnv*, jclass) {
  // Frames the game has presented so far, or -1 before the GPU backend is up.
  uint64_t count = 0;
  return fnc_fps::SwapCount(count) ? jlong(count) : jlong(-1);
}

// Connects the touch pad. False until the game's input driver has started
// SDL's gamepad support; the app calls again until it succeeds.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_fightnight4_volvisionmods_GameActivity_nativeTouchPadAttach(JNIEnv*, jclass) {
  std::lock_guard<std::mutex> lock(touch_mutex);
  if (touch_pad) {
    return JNI_TRUE;
  }
  if (!SDL_WasInit(SDL_INIT_GAMEPAD)) {
    return JNI_FALSE;
  }
  SDL_VirtualJoystickDesc desc;
  SDL_INIT_INTERFACE(&desc);
  desc.type = SDL_JOYSTICK_TYPE_GAMEPAD;
  desc.naxes = SDL_GAMEPAD_AXIS_COUNT;
  desc.nbuttons = kTouchButtons;
  desc.name = "Touch controls";
  SDL_JoystickID id = SDL_AttachVirtualJoystick(&desc);
  if (!id) {
    REXLOG_WARN("Touch controls: could not attach the virtual pad: {}", SDL_GetError());
    return JNI_FALSE;
  }
  touch_pad = SDL_OpenJoystick(id);
  if (touch_pad) {
    REXLOG_INFO("Touch controls: virtual pad connected");
  } else {
    REXLOG_WARN("Touch controls: could not open the virtual pad: {}", SDL_GetError());
    SDL_DetachVirtualJoystick(id);
    return JNI_FALSE;
  }
  return JNI_TRUE;
}

// The whole touch pad state: buttons as a bit mask in SDL_GamepadButton order,
// sticks from -1 to 1 (down and right positive) and triggers 0 or 1.
extern "C" JNIEXPORT void JNICALL Java_com_fightnight4_volvisionmods_GameActivity_nativeTouchPadSet(
    JNIEnv*, jclass, jint buttons, jfloat left_x, jfloat left_y, jfloat right_x, jfloat right_y,
    jfloat left_trigger, jfloat right_trigger) {
  std::lock_guard<std::mutex> lock(touch_mutex);
  if (!touch_pad) {
    return;
  }
  for (int i = 0; i < kTouchButtons; ++i) {
    SDL_SetJoystickVirtualButton(touch_pad, i, (buttons >> i) & 1);
  }
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_LEFTX, StickAxis(left_x));
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_LEFTY, StickAxis(left_y));
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_RIGHTX, StickAxis(right_x));
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_RIGHTY, StickAxis(right_y));
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_LEFT_TRIGGER, TriggerAxis(left_trigger));
  SDL_SetJoystickVirtualAxis(touch_pad, SDL_GAMEPAD_AXIS_RIGHT_TRIGGER,
                             TriggerAxis(right_trigger));
}

#endif
