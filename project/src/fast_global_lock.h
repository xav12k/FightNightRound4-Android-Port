// Cheaper "interrupts off" sections for the recompiled code.
//
// The game switches interrupts off around its smallest atomic operations
// (mfmsr / mtmsrd r13 / a few instructions / mtmsrd), in about 1,300 places, and
// its job, simulation and render threads do so all the time. The runtime
// translates that into its one process-wide recursive mutex, which the generated
// header (fnc_pch.h) takes twice per section: once only to read a counter for
// mfmsr, once for the section itself. A thread that finds the mutex taken goes
// to sleep in the kernel, although the owner needs it for a few nanoseconds.
// In a fight that was over a third of those threads' CPU time on a desktop
// processor and more on a phone's.
//
// Same mutex, same exclusion, used differently:
//   - mfmsr reads a per-thread depth; no lock.
//   - a thread that finds the mutex taken retries for a short while before it
//     sleeps, which the owner of a few-instruction section always beats.
//
// Included in the precompiled header after fnc_pch.h (see CMakeLists.txt).
#pragma once

#include <rex/thread/mutex.h>

#if defined(__x86_64__) || defined(_M_X64)
#include <immintrin.h>
#define FNC_CPU_RELAX() _mm_pause()
#elif defined(__aarch64__) || defined(_M_ARM64)
#define FNC_CPU_RELAX() __asm__ __volatile__("isb")
#else
#define FNC_CPU_RELAX() ((void)0)
#endif

// How many of the current thread's "interrupts off" sections are open.
inline thread_local int fnc_interrupts_off_depth = 0;

inline void fnc_enter_global_lock() {
  auto& mutex = rex::thread::global_critical_region::mutex();
  if (!mutex.try_lock()) {
    bool locked = false;
    // Long enough to outlast another thread's section many times over, short
    // enough not to matter when the runtime holds the mutex for real work.
    for (int attempt = 0; attempt < 500 && !locked; ++attempt) {
      for (int pause = 0; pause < 4; ++pause) {
        FNC_CPU_RELAX();
      }
      locked = mutex.try_lock();
    }
    if (!locked) {
      mutex.lock();
    }
  }
  ++fnc_interrupts_off_depth;
}

inline void fnc_leave_global_lock() {
  --fnc_interrupts_off_depth;
  rex::thread::global_critical_region::mutex().unlock();
}

#undef REX_CHECK_GLOBAL_LOCK
#undef REX_ENTER_GLOBAL_LOCK
#undef REX_LEAVE_GLOBAL_LOCK
// The value mfmsr puts in the register: bit 0x8000 (interrupts enabled) is set
// unless this thread is inside one of its own sections.
#define REX_CHECK_GLOBAL_LOCK() (u64(fnc_interrupts_off_depth ? 0 : 0x8000))
#define REX_ENTER_GLOBAL_LOCK() fnc_enter_global_lock()
#define REX_LEAVE_GLOBAL_LOCK() fnc_leave_global_lock()
