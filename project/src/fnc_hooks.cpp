// Game-specific function overrides for Fight Night Round 4 (default.xex, title 45410894).
// Recompiled functions are weak symbols; defining one here replaces it, and
// __imp__<name> is always the original. Addresses are only valid for that executable.

#include <chrono>
#include <thread>

#include <rex/cvar.h>
#include <rex/logging.h>
#include <rex/ppc.h>

// ---------------------------------------------------------------------------
// GPU waits without spinning.
// sub_82764440 is one step of the game's Direct3D wait loops (the same kind of
// function as sub_82CE41A8 in Fight Night Champion, found with the profiler: it
// and its caller sub_82772590 took about 70% of the render thread). It runs a
// few pause instructions (db16cyc), looks at what the GPU has written back, and
// returns 1 to keep waiting or 0 to stop. The loops call it back to back, so a
// thread waiting for the emulated GPU keeps a big core at full load, which also
// heats the phone and lowers the clocks of every other thread.
// After the first steps of a wait, sleep briefly between steps instead.
// Idea and numbers: zorcerer/fncreborn-android (Apache-2.0), and the same fix in
// RayluanSilva/ufc3-recomp (BSD-3-Clause); no code copied from the latter.
// ---------------------------------------------------------------------------
REXCVAR_DEFINE_BOOL(fnc_gpu_wait_sleep, true, "Game",
                    "Sleep between the steps of the game's GPU wait loops instead of spinning");

extern "C" void __imp__sub_82764440(PPCContext& __restrict ctx, uint8_t* base);
extern "C" void sub_82764440(PPCContext& __restrict ctx, uint8_t* base) {
  __imp__sub_82764440(ctx, base);
  if (ctx.r3.u32 == 0 || !REXCVAR_GET(fnc_gpu_wait_sleep)) {
    return;
  }
  // Steps less than 1 ms apart belong to the same wait; short waits stay
  // spinning so they end as soon as the GPU is there.
  constexpr int kSpinSteps = 32;
  thread_local auto last_step = std::chrono::steady_clock::time_point{};
  thread_local int steps = 0;
  auto now = std::chrono::steady_clock::now();
  steps = now - last_step < std::chrono::milliseconds(1) ? steps + 1 : 0;
  last_step = now;
  if (steps >= kSpinSteps) {
    std::this_thread::sleep_for(std::chrono::microseconds(50));
    last_step = std::chrono::steady_clock::now();
  }
}
