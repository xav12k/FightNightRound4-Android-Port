package com.fnr4.volvisionmods;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Runs the game's audio threads at Android's audio priority, against crackling.
 *
 * The audio frames come from a game thread (the "RWAudioCore" mixer) and the SDK's "Audio Worker"
 * while the game's other threads keep every core busy; when the mixer is late the device gets silence.
 * The idea comes from the WWE 2K14 recomp port by Jarrod (BSD-3-Clause), which raises its audio
 * threads the same way (src/audio_health.h): Android's audio priority (-16), then -8 and -4 where
 * the phone refuses the first. A thread is raised once; the scan repeats because the threads are
 * created after the game starts.
 */
final class AudioPriority {
    private static final String TAG = "FNR4-Audio";
    // Thread names as /proc/self/task/<tid>/comm shows them (cut at 15 characters).
    private static final String[] NAMES = {"RWAudioCore", "Audio Worker", "SDLAudio", "AK::EventManage", "AK::IOThread"};
    private static final int[] TRIES = {-16, -8, -4};
    private static final long FAST_MS = 3000;
    private static final long SLOW_MS = 30000;
    private static final long FAST_FOR_MS = 120000;

    private static Thread worker;

    private AudioPriority() {}

    static synchronized void start(Context context) {
        if (worker != null || !LauncherSettings.bool(context, "audioPrio", true)) {
            return;
        }
        worker = new Thread(AudioPriority::run, "FNR4AudioPrio");
        worker.setDaemon(true);
        worker.start();
    }

    static synchronized void stop() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    private static void run() {
        Set<Integer> done = new HashSet<>();
        long started = System.currentTimeMillis();
        try {
            while (!Thread.currentThread().isInterrupted()) {
                scan(done);
                boolean early = System.currentTimeMillis() - started < FAST_FOR_MS;
                Thread.sleep(early ? FAST_MS : SLOW_MS);
            }
        } catch (InterruptedException ignored) {
            // Stopped with the game.
        }
    }

    private static void scan(Set<Integer> done) {
        File[] tasks = new File("/proc/self/task").listFiles();
        if (tasks == null) {
            return;
        }
        for (File task : tasks) {
            int tid;
            try {
                tid = Integer.parseInt(task.getName());
            } catch (NumberFormatException e) {
                continue;
            }
            if (done.contains(tid)) {
                continue;
            }
            String comm = comm(task);
            if (comm == null || !isAudio(comm)) {
                continue;
            }
            done.add(tid);
            raise(tid, comm);
        }
    }

    private static boolean isAudio(String comm) {
        for (String name : NAMES) {
            if (comm.startsWith(name)) {
                return true;
            }
        }
        return false;
    }

    private static String comm(File task) {
        try (FileInputStream in = new FileInputStream(new File(task, "comm"))) {
            byte[] buffer = new byte[32];
            int n = in.read(buffer);
            return n <= 0 ? null : new String(buffer, 0, n).trim();
        } catch (IOException e) {
            return null;
        }
    }

    private static void raise(int tid, String comm) {
        int before = Process.getThreadPriority(tid);
        for (int priority : TRIES) {
            try {
                Process.setThreadPriority(tid, priority);
            } catch (RuntimeException e) {
                continue;
            }
            if (Process.getThreadPriority(tid) == priority) {
                Log.i(TAG, "audio priority: '" + comm + "' (" + tid + ") " + before + " -> " + priority);
                return;
            }
        }
        Log.i(TAG, "audio priority: '" + comm + "' (" + tid + ") stays at " + before + " (every raise refused)");
    }
}
