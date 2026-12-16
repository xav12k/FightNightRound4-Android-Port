package com.fightnight4.volvisionmods;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.webkit.JavascriptInterface;

/**
 * The "Android" object of the touch overlay (assets/overlay/index.html). It
 * keeps the state of a virtual Xbox 360 pad and sends it to the game's
 * virtual controller whenever something changes. All arguments are strings.
 */
final class OverlayBridge {
    // Button bits in SDL_GamepadButton order (src/fnc_android_jni.cpp).
    private static final int A = 1, B = 1 << 1, X = 1 << 2, Y = 1 << 3, BACK = 1 << 4,
            GUIDE = 1 << 5, START = 1 << 6, L3 = 1 << 7, R3 = 1 << 8, LB = 1 << 9, RB = 1 << 10,
            DUP = 1 << 11, DDOWN = 1 << 12, DLEFT = 1 << 13, DRIGHT = 1 << 14;
    // A swipe of this many pixels in one frame pushes the right stick fully.
    private static final float LOOK_FULL_PIXELS = 40f;
    private static final long LOOK_HOLD_MS = 90;

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable lookRelease = this::releaseLook;
    private int buttons;
    private float leftX, leftY, rightX, rightY, lookX, lookY, leftTrigger, rightTrigger;

    OverlayBridge(Context context) {
        this.context = context;
    }

    private static int bit(String id) {
        switch (id) {
            case "A": return A;
            case "B": return B;
            case "X": return X;
            case "Y": return Y;
            case "BACK": return BACK;
            case "GUIDE": return GUIDE;
            case "START": return START;
            case "L3": return L3;
            case "R3": return R3;
            case "LB": return LB;
            case "RB": return RB;
            case "DUP": return DUP;
            case "DDOWN": return DDOWN;
            case "DLEFT": return DLEFT;
            case "DRIGHT": return DRIGHT;
            default: return 0;
        }
    }

    private static float number(String value) {
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    private synchronized void send() {
        boolean looking = lookX != 0f || lookY != 0f;
        GameActivity.padSet(buttons, leftX, leftY, looking ? lookX : rightX,
                looking ? lookY : rightY, leftTrigger, rightTrigger);
    }

    @JavascriptInterface
    public synchronized void onButton(String id, String down) {
        int mask = bit(id);
        if (mask == 0) {
            return;
        }
        buttons = Boolean.parseBoolean(down) ? buttons | mask : buttons & ~mask;
        send();
    }

    @JavascriptInterface
    public synchronized void onTrigger(String id, String value) {
        float v = number(value) > 0.5f ? 1f : 0f;
        if (id.equals("LT")) {
            leftTrigger = v;
        } else if (id.equals("RT")) {
            rightTrigger = v;
        }
        send();
    }

    /** side is "L" or "R"; the overlay sends up as +1, the pad wants down positive. */
    @JavascriptInterface
    public synchronized void onStick(String side, String x, String y) {
        float sx = clamp(number(x)), sy = clamp(-number(y));
        if (side.equals("L")) {
            leftX = sx;
            leftY = sy;
        } else {
            rightX = sx;
            rightY = sy;
        }
        send();
    }

    /** A swipe on empty screen: pushes the right stick for a moment. */
    @JavascriptInterface
    public synchronized void onLook(String dx, String dy) {
        lookX = clamp(number(dx) / LOOK_FULL_PIXELS);
        lookY = clamp(number(dy) / LOOK_FULL_PIXELS);
        send();
        handler.removeCallbacks(lookRelease);
        handler.postDelayed(lookRelease, LOOK_HOLD_MS);
    }

    private synchronized void releaseLook() {
        lookX = 0f;
        lookY = 0f;
        send();
    }

    /** Lets go of every button and stick, for example when the game goes to the background. */
    synchronized void releaseAll() {
        handler.removeCallbacks(lookRelease);
        buttons = 0;
        leftX = leftY = rightX = rightY = lookX = lookY = leftTrigger = rightTrigger = 0f;
        send();
    }

    @JavascriptInterface
    public void vibrate(String ms) {
        if (!LauncherSettings.bool(context, "vibration", true)) {
            return;
        }
        Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(
                    Math.max(1, Math.min(60, (long) number(ms))),
                    VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    @JavascriptInterface
    public String getLayout() {
        return LauncherSettings.text(context, "layout", null);
    }

    @JavascriptInterface
    public String getSetting(String key) {
        // The overlay asks for "vibrate"; the launcher stores it as "vibration".
        return LauncherSettings.text(context, key.equals("vibrate") ? "vibration" : key, null);
    }

    @JavascriptInterface
    public void onOverlayReady() {}
}
