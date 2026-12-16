package com.fnr4.volvisionmods;

import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

import java.io.File;

/** Runs the game: SDL's activity with this port's native libraries. */
public class GameActivity extends SDLActivity {
    private static final long FPS_INTERVAL_MS = 500;
    private static final long TOUCH_ATTACH_RETRY_MS = 250;

    /** Frames the game has presented so far, or -1 before its renderer is up (libmain.so). */
    private static native long nativeSwapCount();

    /** Connects the touch controls' virtual pad; false until the game's input is up. */
    private static native boolean nativeTouchPadAttach();

    /** Sets the virtual pad: buttons in SDL_GamepadButton order, sticks -1 to 1. */
    private static native void nativeTouchPadSet(int buttons, float leftX, float leftY,
            float rightX, float rightY, float leftTrigger, float rightTrigger);

    /** Sends the virtual pad state to the game; does nothing before the game library is loaded. */
    static void padSet(int buttons, float leftX, float leftY, float rightX, float rightY,
            float leftTrigger, float rightTrigger) {
        try {
            nativeTouchPadSet(buttons, leftX, leftY, rightX, rightY, leftTrigger, rightTrigger);
        } catch (UnsatisfiedLinkError e) {
            // The game library is not loaded yet.
        }
    }

    /** Touch controls setting: shown when no controller is connected, always, or never. */
    static final String TOUCH_AUTO = "auto", TOUCH_ON = "on", TOUCH_OFF = "off";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private FramePerformance framePerformance;
    private TextView fpsView;
    private long fpsLastCount = -1;
    private long fpsLastTime;
    private WebView touchOverlay;
    private OverlayBridge overlayBridge;

    static boolean showFps(Context context) {
        return context.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("show_fps", false);
    }

    static void setShowFps(Context context, boolean show) {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
                .putBoolean("show_fps", show).apply();
    }

    /** SDL's Android audio driver: "" for SDL's choice (AAudio) or "openslES". */
    static String audioDriver(Context context) {
        return context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("audio_driver", "");
    }

    static void setAudioDriver(Context context, String driver) {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
                .putString("audio_driver", driver).apply();
    }

    static String touchControls(Context context) {
        return context.getSharedPreferences("ui", Context.MODE_PRIVATE)
                .getString("touch_controls", TOUCH_AUTO);
    }

    static void setTouchControls(Context context, String mode) {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit()
                .putString("touch_controls", mode).apply();
    }

    /** Whether a physical controller (built in or connected) is present. */
    static boolean controllerConnected() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual()
                    && (device.getSources() & InputDevice.SOURCE_GAMEPAD)
                            == InputDevice.SOURCE_GAMEPAD) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // The native side reads FNC_HOME to find the game files, saves and
        // settings; it has to be set before SDL starts the game's thread.
        try {
            Os.setenv("FNC_HOME", Storage.home(this).getAbsolutePath(), true);
            Os.setenv("FNC_GAME", Storage.gameFolder(this).getAbsolutePath(), true);
            // A custom Vulkan driver installed from the launcher: the runtime
            // hands these to libadrenotools when it opens Vulkan.
            File driver = GpuDriver.library(this);
            if (driver != null) {
                Os.setenv("REX_VULKAN_DRIVER_DIR", driver.getParent() + "/", true);
                Os.setenv("REX_VULKAN_DRIVER_NAME", driver.getName(), true);
                Os.setenv("REX_VULKAN_DRIVER_HOOK_DIR",
                        getApplicationInfo().nativeLibraryDir + "/", true);
                Os.setenv("REX_VULKAN_DRIVER_TMP_DIR", getCodeCacheDir().getAbsolutePath() + "/",
                        true);
            }
            // SDL reads its audio driver from the environment when the game
            // opens audio. Unset, it picks AAudio.
            String audio = audioDriver(this);
            if (audio.isEmpty()) {
                Os.unsetenv("SDL_AUDIO_DRIVER");
            } else {
                Os.setenv("SDL_AUDIO_DRIVER", audio, true);
            }
            // Mesa drivers (Turnip, PanVK) keep compiled shaders on disk only
            // when given a folder: Android has no default one for them. The
            // system drivers ignore these.
            File shaderCache = new File(getCacheDir(), "mesa_shader_cache");
            Os.setenv("MESA_SHADER_CACHE_DIR", shaderCache.getAbsolutePath(), true);
            Os.setenv("MESA_SHADER_CACHE_MAX_SIZE", "512M", true);
            String turnip = GpuDriver.turnipMode(this);
            if (!turnip.isEmpty()) {
                Os.setenv("TU_DEBUG", turnip, true);
            }
        } catch (ErrnoException e) {
            Log.e("FNCReborn", "Could not pass settings to the game", e);
        }
        super.onCreate(savedInstanceState);
        if (LauncherSettings.bool(this, "keepAwake", true)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        framePerformance = FramePerformance.create(this,
                GameSettings.get(this, GameSettings.FRAME_RATE, 30), GameActivity::swapCount);
        String touch = touchControls(this);
        if (touch.equals(TOUCH_ON) || (touch.equals(TOUCH_AUTO) && !controllerConnected())) {
            addTouchControls();
        }
        if (showFps(this)) {
            addFpsView();
        }
    }

    private void addTouchControls() {
        overlayBridge = new OverlayBridge(this);
        touchOverlay = new WebView(this);
        touchOverlay.setBackgroundColor(Color.TRANSPARENT);
        WebSettings web = touchOverlay.getSettings();
        web.setJavaScriptEnabled(true);
        web.setDomStorageEnabled(true);
        web.setAllowFileAccess(true);
        web.setUseWideViewPort(false);
        web.setLoadWithOverviewMode(false);
        web.setTextZoom(100);
        web.setSupportZoom(false);
        web.setMediaPlaybackRequiresUserGesture(false);
        touchOverlay.addJavascriptInterface(overlayBridge, "Android");
        touchOverlay.loadUrl("file:///android_asset/overlay/index.html");
        addContentView(touchOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        handler.post(this::attachTouchPad);
    }

    // The virtual pad can only be connected once the game has started SDL's
    // gamepad support, a moment after the activity is up.
    private void attachTouchPad() {
        if (touchOverlay == null) {
            return;
        }
        boolean attached;
        try {
            attached = nativeTouchPadAttach();
        } catch (UnsatisfiedLinkError e) {
            attached = false;
        }
        if (!attached) {
            handler.postDelayed(this::attachTouchPad, TOUCH_ATTACH_RETRY_MS);
        }
    }

    // In Auto mode the overlay steps aside once a controller is used. The pad
    // stays connected and idle, so the game does not see a disconnect.
    private void hideTouchControlsForController(InputDevice device) {
        if (touchOverlay == null || touchOverlay.getVisibility() != View.VISIBLE
                || device == null || device.isVirtual()
                || (device.getSources() & InputDevice.SOURCE_GAMEPAD)
                        != InputDevice.SOURCE_GAMEPAD
                || !touchControls(this).equals(TOUCH_AUTO)) {
            return;
        }
        overlayBridge.releaseAll();
        touchOverlay.setVisibility(View.GONE);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        hideTouchControlsForController(event.getDevice());
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        hideTouchControlsForController(event.getDevice());
        return super.dispatchGenericMotionEvent(event);
    }

    // A view of the app's window above the game's surface: the system puts it
    // on screen, the game's renderer never sees it.
    private void addFpsView() {
        fpsView = new TextView(this);
        fpsView.setTextColor(Color.WHITE);
        fpsView.setShadowLayer(4, 1, 1, Color.BLACK);
        fpsView.setTextSize(18);
        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        fpsView.setPadding(pad, pad / 2, pad, pad / 2);
        fpsView.setBackgroundColor(0x99000000);
        fpsView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        // Inside the picture (the game is 16:9 and centered), not in the black side bars.
        android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
        int bar = Math.max(0, (screen.widthPixels - screen.heightPixels * 16 / 9) / 2);
        FrameLayout.LayoutParams where = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        where.leftMargin = bar + pad * 2;
        where.topMargin = pad * 2;
        addContentView(fpsView, where);
        handler.postDelayed(this::updateFps, FPS_INTERVAL_MS);
    }

    private void updateFps() {
        if (fpsView == null) {
            return;
        }
        long count;
        try {
            count = nativeSwapCount();
        } catch (UnsatisfiedLinkError e) {
            // The game library is not loaded (yet): try again later.
            count = -1;
        }
        long now = SystemClock.elapsedRealtime();
        if (count >= 0 && fpsLastCount >= 0 && now > fpsLastTime) {
            String heat = Thermal.summary(this);
            fpsView.setText(Math.round((count - fpsLastCount) * 1000.0
                    / (now - fpsLastTime)) + (heat.isEmpty() ? "" : "\n" + heat));
            warnWhenHot();
        }
        fpsLastCount = count;
        fpsLastTime = now;
        handler.postDelayed(this::updateFps, FPS_INTERVAL_MS);
    }

    private long lastHeatWarning;

    // A short message when Android says the phone is hot, at most every 2 minutes.
    private void warnWhenHot() {
        long now = SystemClock.elapsedRealtime();
        if (Thermal.status(this) >= 2 && now - lastHeatWarning > 120_000) {
            lastHeatWarning = now;
            android.widget.Toast.makeText(this,
                    "The phone is hot. Let it cool down if the frame rate drops.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** nativeSwapCount, or -1 while the game library is not loaded. */
    private static long swapCount() {
        try {
            return nativeSwapCount();
        } catch (UnsatisfiedLinkError e) {
            return -1;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        AudioPriority.start(this);
        if (framePerformance != null) {
            framePerformance.start();
        }
    }

    @Override
    protected void onPause() {
        if (overlayBridge != null) {
            overlayBridge.releaseAll();
        }
        if (touchOverlay != null) {
            touchOverlay.evaluateJavascript("if(window.releaseAll)releaseAll()", null);
        }
        if (framePerformance != null) {
            framePerformance.stop();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        AudioPriority.stop();
        if (framePerformance != null) {
            framePerformance.stop();
            framePerformance = null;
        }
        fpsView = null;
        if (touchOverlay != null) {
            touchOverlay.destroy();
            touchOverlay = null;
        }
        overlayBridge = null;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected String[] getLibraries() {
        // SDL is linked into the runtime library, which therefore also carries
        // the JNI entry points SDL's Java classes call.
        return new String[] {"c++_shared", "rexruntime", "main"};
    }
}
