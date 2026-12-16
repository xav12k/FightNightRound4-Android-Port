package com.fightnight4.volvisionmods;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A user-supplied Vulkan driver (usually Mesa Turnip for Adreno GPUs), in the
 * package format other Android emulators use: a zip with a meta.json naming
 * the driver library, and the library itself. It is kept in the app's private
 * storage, the only place Android lets an app load code from.
 */
final class GpuDriver {
    private static final long MAX_PACKAGE_BYTES = 512L << 20;
    private static final int MAX_FILES = 64;

    private GpuDriver() {}

    static File folder(Context context) {
        return new File(context.getFilesDir(), "gpu_driver");
    }

    /** The installed driver's library, or null when the system driver is in use. */
    static File library(Context context) {
        if (useSystem(context)) {
            return null;
        }
        JSONObject meta = readMeta(folder(context));
        if (meta == null) {
            return null;
        }
        File library = new File(folder(context), meta.optString("libraryName"));
        return library.isFile() ? library : null;
    }

    /** A name to show for the installed driver, or null when there is none. */
    static String displayName(Context context) {
        if (!installed(context)) {
            return null;
        }
        JSONObject meta = readMeta(folder(context));
        String name = meta.optString("name");
        String version = meta.optString("driverVersion");
        if (name.isEmpty()) {
            name = meta.optString("libraryName");
        }
        return version.isEmpty() ? name : name + " (" + version + ")";
    }

    /** Replaces the installed driver with the package read from zip. */
    static void install(Context context, InputStream zip) throws IOException {
        File staging = new File(context.getFilesDir(), "gpu_driver.new");
        deleteRecursively(staging);
        if (!staging.mkdirs()) {
            throw new IOException("Could not create " + staging + ".");
        }
        try {
            long total = 0;
            int files = 0;
            byte[] buffer = new byte[1 << 16];
            try (ZipInputStream in = new ZipInputStream(zip)) {
                for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                    if (entry.isDirectory()) {
                        continue;
                    }
                    // Names come from the package: keep only the file name, so
                    // nothing can be written outside the driver folder.
                    String name = new File(entry.getName()).getName();
                    if (name.isEmpty() || name.equals(".") || name.equals("..")) {
                        continue;
                    }
                    if (++files > MAX_FILES) {
                        throw new IOException("This is not a GPU driver package (too many files).");
                    }
                    try (FileOutputStream out = new FileOutputStream(new File(staging, name))) {
                        for (int count; (count = in.read(buffer)) > 0; ) {
                            total += count;
                            if (total > MAX_PACKAGE_BYTES) {
                                throw new IOException("This is not a GPU driver package (too large).");
                            }
                            out.write(buffer, 0, count);
                        }
                    }
                }
            }
            JSONObject meta = readMeta(staging);
            if (meta == null || meta.optString("libraryName").isEmpty()) {
                throw new IOException("This is not a GPU driver package: it has no meta.json "
                        + "naming a driver library.");
            }
            if (!new File(staging, meta.optString("libraryName")).isFile()) {
                throw new IOException("The driver package does not contain "
                        + meta.optString("libraryName") + ".");
            }
            deleteRecursively(folder(context));
            if (!staging.renameTo(folder(context))) {
                throw new IOException("Could not install the driver.");
            }
        } finally {
            deleteRecursively(staging);
        }
    }

    /**
     * The TU_DEBUG value to start the game with ("" for none). It only means
     * something to Mesa Turnip drivers; others ignore it.
     */
    static String turnipMode(Context context) {
        return context.getSharedPreferences("gpu", Context.MODE_PRIVATE).getString("turnip_debug", "");
    }

    static void setTurnipMode(Context context, String mode) {
        context.getSharedPreferences("gpu", Context.MODE_PRIVATE).edit()
                .putString("turnip_debug", mode).apply();
    }

    /** True when the installed driver (if any) is switched off in favor of the system driver. */
    static boolean useSystem(Context context) {
        return context.getSharedPreferences("gpu", Context.MODE_PRIVATE).getBoolean("use_system", false);
    }

    static void setUseSystem(Context context, boolean system) {
        context.getSharedPreferences("gpu", Context.MODE_PRIVATE).edit()
                .putBoolean("use_system", system).apply();
    }

    /** True when a driver package is installed, whether or not it is in use. */
    static boolean installed(Context context) {
        JSONObject meta = readMeta(folder(context));
        return meta != null && new File(folder(context), meta.optString("libraryName")).isFile();
    }

    /** Goes back to the system driver. */
    static void remove(Context context) {
        deleteRecursively(folder(context));
    }

    private static JSONObject readMeta(File folder) {
        File meta = new File(folder, "meta.json");
        if (!meta.isFile()) {
            return null;
        }
        try {
            return new JSONObject(new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
