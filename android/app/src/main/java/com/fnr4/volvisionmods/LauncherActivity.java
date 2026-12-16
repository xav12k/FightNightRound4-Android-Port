package com.fnr4.volvisionmods;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;

/** Full-screen web launcher (assets/launcher). All real work happens in LauncherBridge. */
public final class LauncherActivity extends Activity {
    private WebView web;
    private LauncherBridge bridge;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        CrashReport.install(this);
        String earlier = CrashReport.pending(this);
        if (earlier != null) {
            CrashReport.show(this, earlier, this::start);
            return;
        }
        start();
    }

    private void start() {
        try {
            build();
        } catch (Throwable t) {
            CrashReport.show(this, CrashReport.text(t), null);
        }
    }

    private void build() {
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setDecorFitsSystemWindows(false);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(false);
        s.setLoadWithOverviewMode(false);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        bridge = new LauncherBridge(this, web);
        web.addJavascriptInterface(bridge, "Android");
        setContentView(web);
        hideBars();
        web.setOnApplyWindowInsetsListener((v, insets) -> insets);
        web.loadUrl("file:///android_asset/launcher/index.html");
    }

    private void hideBars() {
        if (web == null && getWindow().peekDecorView() == null) {
            return;
        }
        WindowInsetsController c = getWindow().getDecorView().getWindowInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private void refit() {
        if (web != null) {
            web.post(() -> web.evaluateJavascript("if(window.refit)refit()", null));
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideBars();
            refit();
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        hideBars();
        refit();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            bridge.onResumed();
        }
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.onPause();
        }
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null) {
            web.evaluateJavascript("if(window.onBack)onBack()", null);
        } else {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (uri == null || bridge == null) {
            return;
        }
        switch (request) {
            case LauncherBridge.REQUEST_ISO:
            case LauncherBridge.REQUEST_FOLDER:
                bridge.onPicked(request, uri);
                break;
            case LauncherBridge.REQUEST_DRIVER:
                bridge.onDriverPicked(uri);
                break;
            case LauncherBridge.REQUEST_SAVE_EXPORT:
                bridge.onSaveExport(uri);
                break;
            case LauncherBridge.REQUEST_SAVE_IMPORT:
                bridge.onSaveImport(uri);
                break;
            default:
                break;
        }
    }
}
