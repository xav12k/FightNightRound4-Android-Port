package com.fightnight4.volvisionmods;

import android.content.Context;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Where the game files, saves, settings and log live on the device. The game
 * files go to the app's private storage: shared storage is read through
 * Android's FUSE layer, which made streamed sound and cutscenes run dry. Saves,
 * settings and the log stay in the FNCReborn folder, where the user can reach
 * them.
 */
final class Storage {
    private Storage() {}

    /** True when the app may use a folder the user can reach with a file manager. */
    static boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager();
    }

    /**
     * The FNCReborn folder: /sdcard/FNCReborn once "all files access" is
     * granted, otherwise the app's own external folder (reachable over USB).
     */
    static File home(Context context) {
        if (hasAllFilesAccess()) {
            return new File(Environment.getExternalStorageDirectory(), "FNCReborn");
        }
        File own = context.getExternalFilesDir(null);
        return own != null ? own : context.getFilesDir();
    }

    static File gameFolder(Context context) {
        return new File(context.getFilesDir(), "game");
    }

    /** Where versions up to 0.1.1 installed the game files; null when there is no copy there. */
    static File oldGameFolder(Context context) {
        File old = new File(home(context), "game");
        return new File(old, "default.xex").isFile() ? old : null;
    }

    static boolean isGameInstalled(Context context) {
        return new File(gameFolder(context), "default.xex").isFile();
    }

    /** Creates the folder and, on first use, the settings file from the bundled template. */
    static void prepare(Context context) throws IOException {
        File home = home(context);
        if (!home.isDirectory() && !home.mkdirs()) {
            throw new IOException("Could not create " + home);
        }
        File config = new File(home, "FNCReborn.toml");
        if (config.exists()) {
            return;
        }
        try (InputStream in = context.getAssets().open("FNCReborn.toml");
                FileOutputStream out = new FileOutputStream(config)) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("@HOME@", home.getAbsolutePath());
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
