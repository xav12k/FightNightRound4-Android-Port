package com.fightnight4.volvisionmods;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PerformanceHintManager;
import android.util.Log;
import android.view.Choreographer;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.function.LongSupplier;

/** Places the frame threads on fast cores and optionally reports frame timing to ADPF. */
final class FramePerformance implements Choreographer.FrameCallback {
    private static final String TAG = "FNCReborn";
    // The threads that do each frame's work: the main thread, the game's
    // render and simulation threads and the GPU emulation. Linux cuts thread
    // names at 15 characters, so these are prefixes.
    private static final String[] FRAME_THREADS = {
        "SDLThread", "FGGameRender", "FGGameSim", "GPU Commands",
    };
    private static final long THREAD_SCAN_INTERVAL_MS = 2000;
    private static final File TASKS = new File("/proc/self/task");

    private static native int nativeSdlThreadId();
    private static native long nativeFastCpuMask();
    private static native long nativeGetAffinity(int tid);
    private static native boolean nativeSetAffinity(int tid, long mask);

    private final PerformanceHintManager manager;
    private final LongSupplier swapCount;
    private final long targetNanos;
    private final long fastCpuMask;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int[] frameTids = new int[FRAME_THREADS.length];
    private final long[] originalMasks = new long[FRAME_THREADS.length];
    private PerformanceHintManager.Session session;
    private int[] sessionThreads = new int[0];
    private long lastCount = -1;
    private long lastSwapNanos;
    private boolean running;

    static boolean enabled(Context context) {
        return context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                .getBoolean("performance_hints", true);
    }

    static void setEnabled(Context context, boolean on) {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
                .putBoolean("performance_hints", on).apply();
    }

    static FramePerformance create(Context context, int frameRate, LongSupplier swapCount) {
        PerformanceHintManager manager = enabled(context)
                ? context.getSystemService(PerformanceHintManager.class) : null;
        if (manager != null && manager.getPreferredUpdateRateNanos() < 0) {
            manager = null;
        }
        long fastCpuMask;
        try {
            fastCpuMask = nativeFastCpuMask();
        } catch (UnsatisfiedLinkError e) {
            // SDL handles a missing native library during activity startup.
            return null;
        }
        // FNCReborn.toml: fnc_pin_big_cores = false keeps the frame threads off
        // the fixed fast-core mask and leaves placement to Android and the
        // performance hint (another Xbox 360 port measured pinning as slower).
        if (!GameSettings.getFlag(context, "fnc_pin_big_cores", true)) {
            fastCpuMask = 0;
        }
        if (manager == null && fastCpuMask == 0) {
            return null;
        }
        return new FramePerformance(manager, swapCount, 1_000_000_000L / Math.max(frameRate, 1),
                fastCpuMask);
    }

    private FramePerformance(PerformanceHintManager manager, LongSupplier swapCount,
            long targetNanos, long fastCpuMask) {
        this.manager = manager;
        this.swapCount = swapCount;
        this.targetNanos = targetNanos;
        this.fastCpuMask = fastCpuMask;
    }

    void start() {
        if (running) {
            return;
        }
        running = true;
        lastCount = -1;
        if (manager != null) {
            Choreographer.getInstance().postFrameCallback(this);
        }
        handler.post(this::scanThreads);
    }

    void stop() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        handler.removeCallbacksAndMessages(null);
        for (int i = 0; i < frameTids.length; i++) {
            if (originalMasks[i] != 0 && task(frameTids[i]).isDirectory()) {
                nativeSetAffinity(frameTids[i], originalMasks[i]);
            }
            originalMasks[i] = 0;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        sessionThreads = new int[0];
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) {
            return;
        }
        long count = swapCount.getAsLong();
        if (count >= 0 && lastCount >= 0 && count > lastCount && session != null) {
            long perFrame = (frameTimeNanos - lastSwapNanos) / (count - lastCount);
            if (perFrame > 0) {
                session.reportActualWorkDuration(perFrame);
            }
        }
        if (count != lastCount) {
            lastCount = count;
            lastSwapNanos = frameTimeNanos;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void scanThreads() {
        if (!running) {
            return;
        }
        // Keep TIDs while they are alive: attaching to Java can rename a
        // native thread to Thread-N after we have identified its role.
        for (int i = 0; i < frameTids.length; i++) {
            if (frameTids[i] != 0 && !task(frameTids[i]).isDirectory()) {
                frameTids[i] = 0;
                originalMasks[i] = 0;
            }
        }
        if (hasMissingThread()) {
            findFrameThreads();
        }
        if (manager != null) {
            updateHintSession();
        }
        // Wait until startup has created the frame threads and presented a
        // frame before pinning: child threads inherit their parent's mask.
        if (fastCpuMask != 0 && !hasMissingThread() && swapCount.getAsLong() > 0) {
            placeFrameThreads();
        }
        handler.postDelayed(this::scanThreads, THREAD_SCAN_INTERVAL_MS);
    }

    private boolean hasMissingThread() {
        for (int tid : frameTids) {
            if (tid == 0) {
                return true;
            }
        }
        return false;
    }

    private static File task(int tid) {
        return new File(TASKS, Integer.toString(tid));
    }

    private void findFrameThreads() {
        if (frameTids[0] == 0) {
            int sdlTid = nativeSdlThreadId();
            if (sdlTid != 0 && task(sdlTid).isDirectory()) {
                frameTids[0] = sdlTid;
            }
        }
        File[] tasks = TASKS.listFiles();
        if (tasks == null) {
            return;
        }
        for (File task : tasks) {
            String name;
            try {
                name = new String(Files.readAllBytes(new File(task, "comm").toPath()),
                        StandardCharsets.UTF_8).trim();
            } catch (Exception e) {
                continue;
            }
            for (int i = 1; i < FRAME_THREADS.length; i++) {
                if (frameTids[i] == 0 && name.startsWith(FRAME_THREADS[i])) {
                    try {
                        int tid = Integer.parseInt(task.getName());
                        // A renamed thread can still be tracked for another role.
                        if (Arrays.stream(frameTids).noneMatch(existing -> existing == tid)) {
                            frameTids[i] = tid;
                        }
                    } catch (NumberFormatException ignored) {
                        // Not a thread id.
                    }
                    break;
                }
            }
        }
    }

    private void updateHintSession() {
        int[] found = Arrays.stream(frameTids).filter(tid -> tid != 0).sorted().toArray();
        if (Arrays.equals(found, sessionThreads)) {
            return;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        sessionThreads = found;
        if (found.length != 0) {
            try {
                session = manager.createHintSession(found, targetNanos);
                Log.i(TAG, "Performance hints for " + found.length + " threads, target "
                        + targetNanos / 1000 + " us: " + (session != null ? "on" : "not supported"));
            } catch (IllegalArgumentException | SecurityException e) {
                // A thread can exit between the scan and the ADPF call.
                sessionThreads = new int[0];
            }
        }
    }

    private void placeFrameThreads() {
        for (int i = 0; i < frameTids.length; i++) {
            int tid = frameTids[i];
            long current = nativeGetAffinity(tid);
            long fast = current & fastCpuMask;
            // Respect Android's allowed CPUs and avoid forcing all four onto
            // a single core if Android has taken the other fast CPUs offline.
            if (fast != current && Long.bitCount(fast) >= 2 && nativeSetAffinity(tid, fast)) {
                originalMasks[i] = current;
                Log.i(TAG, "[FNC-CPU] " + FRAME_THREADS[i] + " (" + tid + ") on CPU mask 0x"
                        + Long.toHexString(fast));
            }
        }
    }
}
