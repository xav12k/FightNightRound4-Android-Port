package com.fightnight4.volvisionmods;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copies or shares this app's own log. An app may read its own log lines with logcat without
 * any permission, and they survive a crash of the game process. The text starts with a summary
 * (missing functions found by the debug runtime, fatal lines) followed by the last lines.
 */
final class LogTools {
    private static final int MAX_LINES = 1500;
    private static final int MAX_CHARS = 180_000;
    private static final Pattern MISSING = Pattern.compile("guest address (0x[0-9A-Fa-f]+)");

    private LogTools() {}

    static String collect(Context context) {
        ArrayDeque<String> tail = new ArrayDeque<>();
        TreeSet<String> missing = new TreeSet<>();
        StringBuilder fatal = new StringBuilder();
        String lastKey = "";
        int repeat = 0;
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.contains("[R4-MISSING]") || line.contains("invalid or unregistered function")) {
                        Matcher m = MISSING.matcher(line);
                        if (m.find()) missing.add(m.group(1).toUpperCase().replace("0X", "0x"));
                    }
                    if (line.contains("FATAL") || line.contains("Abort message") || line.contains("Fatal signal")) {
                        fatal.append(line).append('\n');
                    }
                    // Drop vendor/ROM noise that hides the game's own lines.
                    if (line.contains("avc:  denied") || line.contains(" LB      :") || line.contains("MiuiMultiWindowUtils")
                            || line.contains("crash_dump64: failed to get the guest state")
                            || line.contains("qdgralloc") || line.contains("Gralloc4")
                            || line.contains("GraphicBufferAllocator") || line.contains("AHardwareBuffer")) {
                        continue;
                    }
                    // Collapse runs of the same message (ignoring the time and thread columns).
                    String key = line.length() > 33 ? line.substring(33) : line;
                    if (key.equals(lastKey)) {
                        repeat++;
                        continue;
                    }
                    if (repeat > 0) tail.addLast("    ... repeated " + repeat + " more times");
                    repeat = 0;
                    lastKey = key;
                    tail.addLast(line);
                    if (tail.size() > MAX_LINES) tail.removeFirst();
                }
            }
            if (repeat > 0) tail.addLast("    ... repeated " + repeat + " more times");
            p.waitFor();
        } catch (Exception e) {
            return "Could not read the log: " + e;
        }
        StringBuilder out = new StringBuilder();
        out.append("== Fight Night Round 4 log ==\n");
        out.append("Missing functions (").append(missing.size()).append("):\n");
        for (String a : missing) out.append(a).append('\n');
        out.append("\nFatal lines:\n").append(fatal.length() == 0 ? "(none)\n" : fatal.toString());
        out.append("\n== Installed game files (depth 3) ==\n");
        listFiles(Storage.gameFolder(context), "", 0, new int[]{0}, out);
        out.append("\n== Disc contents at install time ==\n");
        try (BufferedReader mr = new BufferedReader(new java.io.FileReader(
                new File(Storage.gameFolder(context), "install-manifest.txt")))) {
            String ml;
            int n = 0;
            while ((ml = mr.readLine()) != null && n++ < 400) out.append(ml).append('\n');
        } catch (Exception e) {
            out.append("(no manifest: reinstall the game from the disc image to create one)\n");
        }
        out.append("\n== Last log lines ==\n");
        for (String l : tail) out.append(l).append('\n');
        String text = out.toString();
        if (text.length() > MAX_CHARS) text = text.substring(0, MAX_CHARS) + "\n...cut...\n";
        return text;
    }

    private static void listFiles(File dir, String indent, int depth, int[] budget, StringBuilder out) {
        File[] kids = dir.listFiles();
        if (kids == null) {
            if (depth == 0) out.append("(game folder missing: ").append(dir).append(")\n");
            return;
        }
        java.util.Arrays.sort(kids);
        int files = 0;
        long bytes = 0;
        for (File k : kids) {
            if (k.isDirectory()) {
                if (budget[0]++ > 250) return;
                out.append(indent).append(k.getName()).append("/\n");
                if (depth < 2) listFiles(k, indent + "  ", depth + 1, budget, out);
            } else {
                files++;
                bytes += k.length();
                if (depth < 2 && budget[0]++ <= 250) {
                    out.append(indent).append(k.getName()).append("  ").append(k.length()).append('\n');
                }
            }
        }
        if (depth >= 2) out.append(indent).append("(").append(files).append(" files, ").append(bytes >> 20).append(" MB)\n");
    }

    static void copy(Activity activity) {
        String text = collect(activity);
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("Round 4 log", text));
        Toast.makeText(activity, "Log copied (" + text.length() / 1024 + " KB)", Toast.LENGTH_LONG).show();
    }

    static void share(Activity activity) {
        String text = collect(activity);
        try {
            File dir = activity.getExternalFilesDir(null);
            if (dir != null) {
                try (FileOutputStream f = new FileOutputStream(new File(dir, "r4-log.txt"))) {
                    f.write(text.getBytes("UTF-8"));
                }
            }
        } catch (Exception ignored) {
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Round 4 log");
        send.putExtra(Intent.EXTRA_TEXT, text);
        activity.startActivity(Intent.createChooser(send, "Share log"));
    }
}
