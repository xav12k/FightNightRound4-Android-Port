package com.fnr4.volvisionmods;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The "Android" object of the launcher page (assets/launcher/index.html).
 * Every method takes strings; getters return JSON text, or null so that the
 * page uses its own defaults.
 */
final class LauncherBridge {
    static final int REQUEST_ISO = 11, REQUEST_FOLDER = 12, REQUEST_DRIVER = 13,
            REQUEST_SAVE_EXPORT = 14, REQUEST_SAVE_IMPORT = 15;
    private static final String GAME_NAME = "Fight Night Round 4";
    private static final long MIN_ISO_BYTES = 1L << 30;

    private final Activity activity;
    private final WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile IsoInstaller installer;
    private volatile boolean busy;
    private volatile String codeInfo = "";
    private boolean launched;

    LauncherBridge(Activity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        applyDefaultsOnce();
    }

    // ---- page callbacks -------------------------------------------------

    private void js(String function, String... args) {
        StringBuilder call = new StringBuilder("if(window.").append(function).append(")")
                .append(function).append("(");
        for (int i = 0; i < args.length; i++) {
            call.append(i > 0 ? "," : "").append(args[i]);
        }
        call.append(")");
        ui.post(() -> web.evaluateJavascript(call.toString(), null));
    }

    private void sendGameStatus() {
        js("onGameStatus", JSONObject.quote(gameInfo().toString()));
    }

    private void sendSetupStatus() {
        js("onSetupStatus", JSONObject.quote(setupStatus().toString()));
    }

    // ---- first start ------------------------------------------------------

    // The launcher shows these values until the user changes them, so the game
    // has to start with the same ones.
    private void applyDefaultsOnce() {
        if (LauncherSettings.text(activity, "defaults_v2", null) != null) {
            return;
        }
        try {
            GameSettings.set(activity, GameSettings.FRAMES_IN_FLIGHT, 2);
            GameSettings.setText(activity, GameSettings.READBACK, "smart");
            GameSettings.setText(activity, GameSettings.PRESENT_EFFECT, "fsr");
        } catch (IOException e) {
            return;
        }
        GameActivity.setTouchControls(activity, GameActivity.TOUCH_ON);
        LauncherSettings.put(activity, "defaults_v2", "1");
    }

    // ---- 1. pick the game ---------------------------------------------------

    @JavascriptInterface
    public void pickIso() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        activity.startActivityForResult(intent, REQUEST_ISO);
    }

    @JavascriptInterface
    public void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        activity.startActivityForResult(intent, REQUEST_FOLDER);
    }

    @JavascriptInterface
    public void autoDetect() {
        if (!Storage.hasAllFilesAccess()) {
            Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + activity.getPackageName()));
            try {
                activity.startActivity(intent);
            } catch (RuntimeException e) {
                activity.startActivity(new Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            toast("Allow file access, then press auto-detect again");
            return;
        }
        new Thread(() -> {
            List<File> roots = new ArrayList<>();
            File storage = Environment.getExternalStorageDirectory();
            roots.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
            roots.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS));
            roots.add(storage);
            File[] cards = new File("/storage").listFiles();
            if (cards != null) {
                for (File card : cards) {
                    if (!card.getName().equals("emulated") && !card.getName().equals("self")) {
                        roots.add(card);
                    }
                }
            }
            File found = null;
            boolean folder = false;
            for (int i = 0; i < roots.size() && found == null; i++) {
                js("onScanProgress", String.valueOf(i * 100 / roots.size()));
                File[] hit = search(roots.get(i), 0);
                if (hit != null) {
                    found = hit[0];
                    folder = found.isDirectory();
                }
            }
            js("onScanProgress", "100");
            if (found == null) {
                toast("No game found. Use Pick ISO or Pick folder");
                return;
            }
            LauncherSettings.put(activity, "game_type", folder ? "folder" : "iso");
            LauncherSettings.put(activity, "game_path", found.getAbsolutePath());
            LauncherSettings.put(activity, "game_uri", "");
            sendGameStatus();
            sendSetupStatus();
        }, "AutoDetect").start();
    }

    /** An .iso of a plausible size, or a folder holding default.xex, within three levels. */
    private static File[] search(File dir, int depth) {
        File[] children = dir.listFiles();
        if (children == null || depth > 3) {
            return null;
        }
        for (File child : children) {
            if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(".iso")
                    && child.length() > MIN_ISO_BYTES) {
                return new File[] {child};
            }
            if (child.isFile() && child.getName().equalsIgnoreCase("default.xex")
                    && child.length() == 16723968L) {
                return new File[] {dir};
            }
        }
        for (File child : children) {
            if (child.isDirectory() && !child.getName().startsWith(".")
                    && !child.getName().equals("Android")) {
                File[] hit = search(child, depth + 1);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private JSONObject gameInfo() {
        JSONObject info = new JSONObject();
        try {
            String type = LauncherSettings.text(activity, "game_type", "");
            String path = LauncherSettings.text(activity, "game_path", "");
            String uri = LauncherSettings.text(activity, "game_uri", "");
            boolean chosen = !type.isEmpty() && (!path.isEmpty() || !uri.isEmpty());
            boolean installed = Storage.isGameInstalled(activity);
            info.put("chosen", chosen || installed);
            info.put("type", chosen ? type : "installed");
            info.put("name", GAME_NAME);
            info.put("path", chosen ? (!path.isEmpty() ? path : uri) : Storage.gameFolder(activity).getPath());
        } catch (JSONException ignored) {
            // Cannot happen for plain values.
        }
        return info;
    }

    @JavascriptInterface
    public String getGameInfo() {
        return gameInfo().toString();
    }

    void onPicked(int request, Uri uri) {
        try {
            activity.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (RuntimeException ignored) {
            // Not every provider offers a persistable grant; the copy happens right away anyway.
        }
        LauncherSettings.put(activity, "game_type", request == REQUEST_ISO ? "iso" : "folder");
        LauncherSettings.put(activity, "game_uri", uri.toString());
        LauncherSettings.put(activity, "game_path", "");
        sendGameStatus();
        sendSetupStatus();
    }

    // ---- 3. set up: prepare the game files --------------------------------------

    @JavascriptInterface
    public synchronized void prepareCode() {
        if (busy) {
            return;
        }
        String type = LauncherSettings.text(activity, "game_type", "");
        String path = LauncherSettings.text(activity, "game_path", "");
        String uriText = LauncherSettings.text(activity, "game_uri", "");
        if (type.isEmpty() || (path.isEmpty() && uriText.isEmpty())) {
            codeInfo = Storage.isGameInstalled(activity) ? "" : "Pick the game first";
            sendSetupStatus();
            return;
        }
        busy = true;
        codeInfo = "Preparing the game files...";
        final IsoInstaller running = new IsoInstaller();
        installer = running;
        new Thread(() -> {
            String error = "";
            try {
                Storage.prepare(activity);
                File game = Storage.gameFolder(activity);
                if (type.equals("iso")) {
                    installIso(running, game, path, uriText);
                } else {
                    installFolder(running, game, path, uriText);
                }
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            codeInfo = error.isEmpty() ? "Game files ready" : error;
            busy = false;
            installer = null;
            js("onScanProgress", "100");
            sendSetupStatus();
        }, "PrepareCode").start();
        pollProgress(running);
    }

    private void pollProgress(IsoInstaller running) {
        if (installer != running) {
            return;
        }
        long total = running.bytesTotal.get();
        if (total > 0) {
            js("onScanProgress", String.valueOf(running.bytesDone.get() * 100 / total));
        }
        ui.postDelayed(() -> pollProgress(running), 500);
    }

    private void installIso(IsoInstaller running, File game, String path, String uriText)
            throws IOException {
        if (!path.isEmpty()) {
            try (FileInputStream stream = new FileInputStream(path);
                    FileChannel channel = stream.getChannel()) {
                running.install(channel, game);
            }
            return;
        }
        try (ParcelFileDescriptor descriptor = activity.getContentResolver()
                .openFileDescriptor(Uri.parse(uriText), "r")) {
            if (descriptor == null) {
                throw new IOException("Could not open the selected file.");
            }
            try (FileInputStream stream = new FileInputStream(descriptor.getFileDescriptor());
                    FileChannel channel = stream.getChannel()) {
                running.install(channel, game);
            }
        }
    }

    // An extracted game folder is copied into the app's storage, like the disc image.
    private void installFolder(IsoInstaller running, File game, String path, String uriText)
            throws IOException {
        if (!path.isEmpty()) {
            File root = new File(path);
            File xex = new File(root, "default.xex");
            if (!xex.isFile()) {
                throw new IOException("This folder has no default.xex.");
            }
            long total = size(root);
            running.bytesTotal.set(total);
            copyFiles(running, root, game);
            verifyXex(game);
            return;
        }
        Uri tree = Uri.parse(uriText);
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        running.bytesTotal.set(1);
        copyTree(running, tree, rootId, game, true);
        verifyXex(game);
    }

    private static long size(File dir) {
        long total = 0;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (!child.getName().equalsIgnoreCase("$SystemUpdate")) {
                    total += child.isDirectory() ? size(child) : child.length();
                }
            }
        }
        return total;
    }

    private void copyFiles(IsoInstaller running, File from, File to) throws IOException {
        File[] children = from.listFiles();
        if (children == null) {
            return;
        }
        if (!to.isDirectory() && !to.mkdirs()) {
            throw new IOException("Could not create " + to);
        }
        for (File child : children) {
            if (running.cancel.get()) {
                throw new IOException("Cancelled.");
            }
            if (child.getName().equalsIgnoreCase("$SystemUpdate")) {
                continue;
            }
            File target = new File(to, child.getName());
            if (child.isDirectory()) {
                copyFiles(running, child, target);
            } else {
                try (InputStream in = new FileInputStream(child)) {
                    copyStream(running, in, target);
                }
            }
        }
    }

    private void copyTree(IsoInstaller running, Uri tree, String parentId, File to, boolean root)
            throws IOException {
        if (!to.isDirectory() && !to.mkdirs()) {
            throw new IOException("Could not create " + to);
        }
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE};
        List<String[]> entries = new ArrayList<>();
        try (android.database.Cursor cursor = activity.getContentResolver()
                .query(children, columns, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                entries.add(new String[] {cursor.getString(0), cursor.getString(1),
                        cursor.getString(2), String.valueOf(cursor.getLong(3))});
            }
        }
        for (String[] entry : entries) {
            if (running.cancel.get()) {
                throw new IOException("Cancelled.");
            }
            String name = entry[1];
            if (name == null || name.contains("/") || name.equals("..")
                    || name.equalsIgnoreCase("$SystemUpdate")) {
                continue;
            }
            File target = new File(to, name);
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(entry[2])) {
                copyTree(running, tree, entry[0], target, false);
            } else {
                running.bytesTotal.addAndGet(Long.parseLong(entry[3]));
                Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, entry[0]);
                try (InputStream in = activity.getContentResolver().openInputStream(file)) {
                    if (in != null) {
                        copyStream(running, in, target);
                    }
                }
            }
        }
    }

    private static void copyStream(IsoInstaller running, InputStream in, File target)
            throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create " + parent);
        }
        byte[] buffer = new byte[1 << 20];
        try (OutputStream out = new FileOutputStream(target)) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                running.bytesDone.addAndGet(n);
            }
        }
    }

    // The copied default.xex has to be the one this port was built for.
    private static void verifyXex(File game) throws IOException {
        File xex = new File(game, "default.xex");
        long hash = 0xCBF29CE484222325L;
        try (InputStream in = new FileInputStream(xex)) {
            byte[] buffer = new byte[1 << 16];
            int n;
            while ((n = in.read(buffer)) > 0) {
                for (int i = 0; i < n; i++) {
                    hash = (hash ^ (buffer[i] & 0xFF)) * 0x100000001B3L;
                }
            }
        }
        if (!IsoInstaller.isExpectedXex(xex.length(), hash)) {
            xex.delete();
            throw new IOException("This is a different game or release. This port needs "
                    + "Fight Night Round 4 (USA, Europe) for Xbox 360.");
        }
    }

    private JSONObject setupStatus() {
        JSONObject status = new JSONObject();
        try {
            boolean game = gameInfo().optBoolean("chosen");
            boolean code = Storage.isGameInstalled(activity);
            String graphics = vulkanProblem();
            status.put("game", game);
            status.put("code", code);
            status.put("graphics", graphics.isEmpty());
            status.put("codeInfo", busy ? codeInfo : code ? "Game files ready"
                    : !codeInfo.isEmpty() ? codeInfo : "Game files not prepared yet");
            status.put("gfxInfo", graphics.isEmpty() ? vulkanText() : graphics);
        } catch (JSONException ignored) {
            // Plain values.
        }
        return status;
    }

    @JavascriptInterface
    public String getSetupStatus() {
        return setupStatus().toString();
    }

    private int vulkanVersion() {
        for (FeatureInfo feature : activity.getPackageManager().getSystemAvailableFeatures()) {
            if (PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(feature.name)) {
                return feature.version;
            }
        }
        return 0;
    }

    private String vulkanText() {
        int v = vulkanVersion();
        return v == 0 ? "" : "Vulkan " + (v >> 22) + "." + ((v >> 12) & 0x3FF);
    }

    /** Empty when a Vulkan 1.1 device and a loadable driver are present, else the reason. */
    private String vulkanProblem() {
        if (vulkanVersion() < 0x401000) {
            return "This phone has no Vulkan 1.1 GPU";
        }
        if (GpuDriver.installed(activity) && !GpuDriver.useSystem(activity)
                && GpuDriver.library(activity) == null) {
            return "The selected GPU driver is missing";
        }
        return "";
    }

    // ---- 2. play -------------------------------------------------------------------

    @JavascriptInterface
    public void launchGame(String mode) {
        if (!Storage.isGameInstalled(activity)) {
            sendSetupStatus();
            return;
        }
        try {
            Storage.prepare(activity);
        } catch (IOException e) {
            toast(e.getMessage() != null ? e.getMessage() : e.toString());
            return;
        }
        launched = true;
        ui.post(() -> activity.startActivity(new Intent(activity, GameActivity.class)));
    }

    /** Called when the launcher comes back to the front. */
    void onResumed() {
        if (launched) {
            launched = false;
            backUpSaves();
            js("onGameExit");
        }
    }

    @JavascriptInterface
    public void quit() {
        ui.post(activity::finishAndRemoveTask);
    }

    // ---- settings --------------------------------------------------------------------

    @JavascriptInterface
    public void setSetting(String key, String value) {
        LauncherSettings.put(activity, key, value);
        try {
            apply(key, value);
        } catch (IOException | RuntimeException e) {
            toast(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    @JavascriptInterface
    public String getSetting(String key) {
        return LauncherSettings.text(activity, key, null);
    }

    private void apply(String key, String value) throws IOException {
        switch (key) {
            case "fps":
                // The game's timer runs at 30 or 60; "20" has no counterpart, so it stays at 30.
                GameSettings.set(activity, GameSettings.FRAME_RATE, value.equals("60") ? 60 : 30);
                break;
            case "res":
                // Whole multiples of 1280x720 only: 720p, or 1440p for the larger choices.
                GameSettings.set(activity, GameSettings.RESOLUTION_SCALE,
                        value.startsWith("1600") || value.startsWith("1920") ? 2 : 1);
                break;
            case "upscale":
                GameSettings.setText(activity, GameSettings.PRESENT_EFFECT,
                        value.equals("fsr-sharp") ? "fsr" : value.equals("fsr-soft") ? "cas"
                                : "bilinear");
                break;
            case "queue":
                GameSettings.set(activity, GameSettings.FRAMES_IN_FLIGHT,
                        Math.max(1, Math.min(3, Integer.parseInt(value))));
                break;
            case "texRead":
                // "off" is the fast mode of the FNC Reborn Android launcher: smart readback that
                // skips buffers the game resolves the same way every frame (about a quarter
                // less GPU-thread work; fighters or ropes can vanish for a moment).
                GameSettings.setText(activity, GameSettings.READBACK,
                        value.equals("always") ? "full" : "smart");
                GameSettings.setFlag(activity, GameSettings.READBACK_SKIP, value.equals("off"));
                break;
            case "turnip":
                GpuDriver.setTurnipMode(activity,
                        value.equals("on") ? "sysmem" : value.equals("off") ? "gmem" : "");
                break;
            case "fpsMeter":
                GameActivity.setShowFps(activity, Boolean.parseBoolean(value));
                break;
            case "perfHints":
                FramePerformance.setEnabled(activity, Boolean.parseBoolean(value));
                break;
            case "audioOut":
                GameActivity.setAudioDriver(activity, value.equals("opensl") ? "openslES" : "");
                break;
            case "audioBuf": {
                int frames = Math.round(Integer.parseInt(value) * 48f / 16f) * 16;
                GameSettings.set(activity, GameSettings.AUDIO_BUFFER, frames);
                // The game queues 256-sample frames; the queue must outlast the buffer.
                GameSettings.set(activity, GameSettings.AUDIO_QUEUE,
                        Math.min(64, Math.max(8, frames / 128)));
                break;
            }
            case "audioMode":
                GameSettings.set(activity, GameSettings.AUDIO_CHANNELS,
                        value.equals("surround") ? 6 : value.equals("auto") ? 0 : 2);
                break;
            case "audioPrio":
                LauncherSettings.put(activity, "audioPrio", value);
                break;
            case "audioPace":
                GameSettings.setFlag(activity, GameSettings.AUDIO_PACED, Boolean.parseBoolean(value));
                break;
            case "audioLowLat":
                GameSettings.setFlag(activity, GameSettings.AUDIO_LOW_LATENCY, Boolean.parseBoolean(value));
                break;
            case "touch":
                GameActivity.setTouchControls(activity, value.equals("always")
                        ? GameActivity.TOUCH_ON : value.equals("off")
                        ? GameActivity.TOUCH_OFF : GameActivity.TOUCH_AUTO);
                break;
            case "recordAudio":
                GameSettings.set(activity, GameSettings.AUDIO_DUMP_SECONDS,
                        value.equals("off") ? 0 : Integer.parseInt(value));
                break;
            case "profiler": {
                boolean on = Boolean.parseBoolean(value);
                GameSettings.setFlag(activity, GameSettings.PROFILE, on);
                GameSettings.setFlag(activity, GameSettings.GPU_TIMING, on);
                break;
            }
            case "driver":
                GpuDriver.setUseSystem(activity, value.equals("system"));
                break;
            default:
                // scale, preset, tsize, topacity, volume, lang, keepAwake, autoBackup,
                // vibration and the cheat toggles are only stored: the overlay and the
                // game screen read them from the launcher's settings.
                break;
        }
    }

    // ---- 8. logs ------------------------------------------------------------------------

    @JavascriptInterface
    public String getLogs() {
        return LogTools.collect(activity);
    }

    @JavascriptInterface
    public void copyText(String text) {
        ClipboardManager clipboard =
                (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("log", text));
        }
    }

    @JavascriptInterface
    public void copyLogs() {
        ui.post(() -> LogTools.copy(activity));
    }

    @JavascriptInterface
    public void shareLogs() {
        ui.post(() -> LogTools.share(activity));
    }

    @JavascriptInterface
    public void clearLogs() {
        File[] files = Storage.home(activity).listFiles();
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (name.startsWith("FNCReborn") && name.contains(".log") || name.equals("profiler.log")) {
                    file.delete();
                }
            }
        }
        js("onLogs", JSONObject.quote(""));
    }

    // ---- 9. saves ----------------------------------------------------------------------

    private static boolean isSaveFile(File home, File file) {
        String name = file.getName();
        if (file.getParentFile().equals(home)) {
            return !(name.endsWith(".toml") || name.contains(".log") || name.equals("audio_dump.wav"));
        }
        return true;
    }

    private List<File> saveFiles() {
        File home = Storage.home(activity);
        List<File> files = new ArrayList<>();
        collect(home, home, files);
        return files;
    }

    private void collect(File home, File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collect(home, child, out);
            } else if (isSaveFile(home, child)) {
                out.add(child);
            }
        }
    }

    @JavascriptInterface
    public String getSaveInfo() {
        List<File> files = saveFiles();
        JSONObject info = new JSONObject();
        try {
            info.put("hasSave", !files.isEmpty());
            long newest = 0;
            for (File file : files) {
                newest = Math.max(newest, file.lastModified());
            }
            if (newest > 0) {
                long minutes = Math.max(0, (System.currentTimeMillis() - newest) / 60000);
                info.put("ago", minutes < 60 ? minutes + "m ago" : minutes < 1440
                        ? minutes / 60 + "h ago" : minutes / 1440 + "d ago");
            }
            info.put("slot", files.size() + " files");
        } catch (JSONException ignored) {
            // Plain values.
        }
        return info.toString();
    }

    @JavascriptInterface
    public void exportSave() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "FightNight4_saves.zip");
        activity.startActivityForResult(intent, REQUEST_SAVE_EXPORT);
    }

    @JavascriptInterface
    public void importSave() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        activity.startActivityForResult(intent, REQUEST_SAVE_IMPORT);
    }

    void onSaveExport(Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out != null) {
                    writeSaveZip(out);
                    ok = true;
                }
            } catch (IOException | RuntimeException ignored) {
                // Reported through ok.
            }
            js("onSaveStatus", "'export'", String.valueOf(ok));
        }, "SaveExport").start();
    }

    private void writeSaveZip(OutputStream out) throws IOException {
        File home = Storage.home(activity);
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            byte[] buffer = new byte[1 << 16];
            for (File file : saveFiles()) {
                String name = home.toURI().relativize(file.toURI()).getPath();
                zip.putNextEntry(new ZipEntry(name));
                try (InputStream in = new FileInputStream(file)) {
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        zip.write(buffer, 0, n);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    void onSaveImport(Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            File home = Storage.home(activity);
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    Storage.prepare(activity);
                    readSaveZip(in, home);
                    ok = true;
                }
            } catch (IOException | RuntimeException ignored) {
                // Reported through ok.
            }
            js("onSaveStatus", "'import'", String.valueOf(ok));
        }, "SaveImport").start();
    }

    private static void readSaveZip(InputStream in, File home) throws IOException {
        String root = home.getCanonicalPath() + File.separator;
        byte[] buffer = new byte[1 << 16];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                File target = new File(home, entry.getName());
                // No entry may leave the game's folder, and the settings file stays as it is.
                if (!target.getCanonicalPath().startsWith(root) || entry.isDirectory()
                        || !isSaveFile(home, target)) {
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Could not create " + parent);
                }
                try (OutputStream out = new FileOutputStream(target)) {
                    int n;
                    while ((n = zip.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
    }

    // After a game, a copy of the saves goes to Downloads when the user asked for it.
    private void backUpSaves() {
        if (!LauncherSettings.bool(activity, "autoBackup", false) || !Storage.hasAllFilesAccess()
                || saveFiles().isEmpty()) {
            return;
        }
        new Thread(() -> {
            File target = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "FightNight4_saves_backup.zip");
            try (OutputStream out = new FileOutputStream(target)) {
                writeSaveZip(out);
            } catch (IOException ignored) {
                // A missed backup is not worth interrupting the user.
            }
        }, "SaveBackup").start();
    }

    // ---- 10. shader cache ------------------------------------------------------------------

    @JavascriptInterface
    public void clearShaderCache() {
        new Thread(() -> {
            deleteRecursively(new File(activity.getCacheDir(), "mesa_shader_cache"));
            deleteRecursively(new File(activity.getCodeCacheDir(), "shaders"));
            File[] cached = Storage.home(activity).listFiles();
            if (cached != null) {
                for (File file : cached) {
                    if (file.getName().toLowerCase(Locale.ROOT).contains("pipeline")
                            || file.getName().toLowerCase(Locale.ROOT).contains("shader_cache")) {
                        deleteRecursively(file);
                    }
                }
            }
            toast("Shader cache cleared");
        }, "ClearShaders").start();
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

    // ---- 11. device information ---------------------------------------------------------------

    @JavascriptInterface
    public String getGpuInfo() {
        JSONObject info = new JSONObject();
        try {
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            ((ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE))
                    .getMemoryInfo(memory);
            String[] gl = glStrings();
            info.put("gpu", gl[0]);
            info.put("vendor", gl[1]);
            info.put("vulkan", vulkanText().replace("Vulkan ", ""));
            String driver = GpuDriver.displayName(activity);
            info.put("driver", driver != null && !GpuDriver.useSystem(activity) ? driver
                    : "System driver");
            info.put("ram", Math.round(memory.totalMem / 1073741824.0) + " GB");
            info.put("cpu", Runtime.getRuntime().availableProcessors() + " cores");
            info.put("android", Build.VERSION.RELEASE);
            info.put("device", Build.MANUFACTURER + " " + Build.MODEL);
        } catch (JSONException ignored) {
            // Plain values.
        }
        return info.toString();
    }

    // The GPU's name comes from a throwaway OpenGL ES context.
    private static String[] glStrings() {
        String[] result = {"Unknown", ""};
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) {
            return result;
        }
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        try {
            int[] attributes = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)
                    || count[0] == 0) {
                return result;
            }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                    new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            if (EGL14.eglMakeCurrent(display, surface, surface, context)) {
                String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
                String vendor = GLES20.glGetString(GLES20.GL_VENDOR);
                result[0] = renderer != null ? renderer : "Unknown";
                result[1] = vendor != null ? vendor : "";
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, surface);
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context);
            }
            EGL14.eglTerminate(display);
        }
        return result;
    }

    @JavascriptInterface
    public String getDeviceInfo() {
        JSONObject info = new JSONObject();
        try {
            Intent battery = activity.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int level = battery != null ? battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) : -1;
            int scale = battery != null ? battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100) : 100;
            float temp = Thermal.batteryTemp(activity);
            info.put("battery", level < 0 ? 0 : level * 100 / scale);
            info.put("temp", Float.isNaN(temp) ? 0 : Math.round(temp));
            info.put("pad", GameActivity.controllerConnected());
        } catch (JSONException ignored) {
            // Plain values.
        }
        return info.toString();
    }

    // ---- 12. GPU drivers -----------------------------------------------------------------------

    @JavascriptInterface
    public String getDrivers() {
        return driversJson();
    }

    private String driversJson() {
        JSONArray list = new JSONArray();
        try {
            list.put(new JSONObject().put("id", "system").put("name", "System driver")
                    .put("info", "Built-in"));
            if (GpuDriver.installed(activity)) {
                String name = GpuDriver.displayName(activity);
                list.put(new JSONObject().put("id", "custom")
                        .put("name", name != null ? name : "Custom driver")
                        .put("info", "Installed"));
            }
        } catch (JSONException ignored) {
            // Plain values.
        }
        return list.toString();
    }

    @JavascriptInterface
    public void installDriver() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        activity.startActivityForResult(intent, REQUEST_DRIVER);
    }

    void onDriverPicked(Uri zip) {
        new Thread(() -> {
            try (InputStream in = activity.getContentResolver().openInputStream(zip)) {
                if (in == null) {
                    throw new IOException("Could not open the selected file.");
                }
                GpuDriver.install(activity, in);
                GpuDriver.setUseSystem(activity, false);
                LauncherSettings.put(activity, "driver", "custom");
            } catch (IOException | RuntimeException e) {
                toast(e.getMessage() != null ? e.getMessage() : e.toString());
            }
            js("onDrivers", JSONObject.quote(driversJson()));
            sendSetupStatus();
        }, "InstallDriver").start();
    }

    @JavascriptInterface
    public void deleteDriver(String id) {
        if (!id.equals("system")) {
            GpuDriver.remove(activity);
            GpuDriver.setUseSystem(activity, false);
            LauncherSettings.put(activity, "driver", "system");
        }
        js("onDrivers", JSONObject.quote(driversJson()));
    }

    // ---- 13. layout, 14. about -------------------------------------------------------------------

    @JavascriptInterface
    public void setLayout(String json) {
        LauncherSettings.put(activity, "layout", json);
    }

    @JavascriptInterface
    public String getLayout() {
        return LauncherSettings.text(activity, "layout", null);
    }

    @JavascriptInterface
    public void openRemap() {
        ui.post(() -> activity.startActivity(new Intent(activity, ControlsActivity.class)));
    }

    @JavascriptInterface
    public String getVersion() {
        try {
            return activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    @JavascriptInterface
    public void openUrl(String url) {
        if (url.startsWith("https://") || url.startsWith("http://")) {
            ui.post(() -> activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))));
        }
    }

    @JavascriptInterface
    public void openSite(String url) {
        openUrl(url);
    }

    @JavascriptInterface
    public void checkUpdate() {
        toast("There is no update server yet");
    }

    @JavascriptInterface
    public String getNews() {
        return "[]";
    }

    /** No cheat is implemented, so the page hides the cheats card. */
    @JavascriptInterface
    public String getFeatures() {
        return "{\"hide\":[\"cheats\"]}";
    }

    @JavascriptInterface
    public void openSection(String id) {}

    @JavascriptInterface
    public void onLauncherReady() {}

    private void toast(String text) {
        ui.post(() -> Toast.makeText(activity, text, Toast.LENGTH_LONG).show());
    }
}
