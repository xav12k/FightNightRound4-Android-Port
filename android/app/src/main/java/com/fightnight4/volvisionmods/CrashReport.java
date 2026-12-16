package com.fightnight4.volvisionmods;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Saves the error of a crash to a text file and shows it on the next start. */
final class CrashReport {
    private CrashReport() {}

    private static File file(Context context) {
        return new File(context.getFilesDir(), "last_crash.txt");
    }

    static String text(Throwable t) {
        StringWriter writer = new StringWriter();
        t.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    static void install(Context context) {
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            save(app, text(error));
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    static void save(Context context, String report) {
        try (FileOutputStream out = new FileOutputStream(file(context))) {
            out.write(report.getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException ignored) {
            // Nothing more can be done while crashing.
        }
    }

    /** The saved report, or null. */
    static String pending(Context context) {
        try {
            File f = file(context);
            return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)
                    : null;
        } catch (java.io.IOException e) {
            return null;
        }
    }

    static void clear(Context context) {
        file(context).delete();
    }

    /** A screen with the report; the button copies it and goes on (or closes). */
    static void show(Activity activity, String report, Runnable onContinue) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(Color.BLACK);
        column.setPadding(32, 32, 32, 32);
        TextView title = new TextView(activity);
        title.setText("The app crashed. Copy this and send it.");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        column.addView(title);
        ScrollView scroll = new ScrollView(activity);
        TextView body = new TextView(activity);
        body.setText(report);
        body.setTextColor(0xFFCCCCCC);
        body.setTextSize(11);
        body.setTextIsSelectable(true);
        scroll.addView(body);
        column.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        Button copy = new Button(activity);
        copy.setText("Copy");
        copy.setGravity(Gravity.CENTER);
        copy.setOnClickListener(v -> {
            ClipboardManager clip =
                    (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            clip.setPrimaryClip(ClipData.newPlainText("crash", report));
            copy.setText("Copied");
        });
        column.addView(copy);
        Button go = new Button(activity);
        go.setText(onContinue != null ? "Try again" : "Close");
        go.setOnClickListener(v -> {
            clear(activity);
            if (onContinue != null) {
                onContinue.run();
            } else {
                activity.finish();
            }
        });
        column.addView(go);
        activity.setContentView(column);
    }
}
