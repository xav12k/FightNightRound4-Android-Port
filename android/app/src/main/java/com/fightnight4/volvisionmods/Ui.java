package com.fightnight4.volvisionmods;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The look shared by the launcher's screens: the colours of the app icon, and
 * a gold outline on whatever has focus, so D-pad navigation is easy to follow.
 */
final class Ui {
    private Ui() {}

    static final int BACKGROUND = 0xFF141414;
    static final int SURFACE = 0xFF212121;
    static final int SURFACE_FOCUSED = 0xFF2E2E2E;
    static final int RED = 0xFFD11A22;
    static final int RED_FOCUSED = 0xFFE8333B;
    static final int GOLD = 0xFFF2C14E;
    static final int TEXT = 0xFFF4F1EA;
    static final int MUTED = 0xFFA8A39A;

    /** Content wider than this is centred; on a handheld in landscape the rows stay readable. */
    private static final int MAX_WIDTH_DP = 720;

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable shape(Context context, int fill, boolean outline) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, 12));
        if (outline) {
            shape.setStroke(dp(context, 2), GOLD);
        }
        return shape;
    }

    /** Rounded background that lights up with a gold outline when focused or pressed. */
    static Drawable background(Context context, int fill, int focusedFill) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {android.R.attr.state_pressed}, shape(context, focusedFill, true));
        states.addState(new int[] {android.R.attr.state_focused}, shape(context, focusedFill, true));
        states.addState(new int[] {}, shape(context, fill, false));
        return states;
    }

    /** Dark window with a centred, scrollable column; returns the column to fill. */
    static LinearLayout page(Activity activity) {
        activity.getWindow().setStatusBarColor(BACKGROUND);
        activity.getWindow().setNavigationBarColor(BACKGROUND);

        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 24);
        column.setPadding(pad, pad, pad, pad);

        int screen = activity.getResources().getDisplayMetrics().widthPixels;
        FrameLayout centre = new FrameLayout(activity);
        centre.addView(column, new FrameLayout.LayoutParams(
                Math.min(screen, dp(activity, MAX_WIDTH_DP)), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));

        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        scroll.addView(centre);
        activity.setContentView(scroll);
        return column;
    }

    /** The icon, the screen's title and a line under it. */
    static void header(Activity activity, LinearLayout parent, String title, String subtitle) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(activity.getDrawable(R.mipmap.ic_launcher));
        int size = dp(activity, 64);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(size, size);
        iconParams.rightMargin = dp(activity, 16);
        row.addView(icon, iconParams);

        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(activity, title, 26, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        text.addView(name);
        text.addView(text(activity, subtitle, 14, MUTED));
        row.addView(text);

        parent.addView(row);
    }

    static TextView text(Context context, String value, float sizeSp, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        return view;
    }

    /** A gold heading above a group of rows. */
    static void section(Context context, LinearLayout parent, String title) {
        TextView view = text(context, title, 15, GOLD);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 24);
        params.bottomMargin = dp(context, 4);
        parent.addView(view, params);
    }

    /** A block of information text on a card. */
    static TextView card(Context context, LinearLayout parent) {
        TextView view = text(context, "", 15, TEXT);
        int pad = dp(context, 16);
        view.setPadding(pad, pad, pad, pad);
        view.setBackground(shape(context, SURFACE, false));
        view.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 20);
        parent.addView(view, params);
        return view;
    }

    /** A button for an action; primary ones are red. */
    static Button button(Context context, LinearLayout parent, String label, boolean primary,
            View.OnClickListener action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(primary ? 18 : 16);
        button.setTextColor(TEXT);
        if (primary) {
            button.setTypeface(Typeface.DEFAULT_BOLD);
        }
        button.setStateListAnimator(null);
        button.setBackground(primary ? background(context, RED, RED_FOCUSED)
                                     : background(context, SURFACE, SURFACE_FOCUSED));
        button.setMinHeight(dp(context, primary ? 60 : 52));
        button.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 8);
        parent.addView(button, params);
        return button;
    }

    static Row row(Context context, LinearLayout parent, String label, View.OnClickListener action) {
        Row row = new Row(context, label);
        row.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, 8);
        parent.addView(row, params);
        return row;
    }

    /**
     * A setting: its name on the left, its value on the right and an optional
     * note below. Pressing it (A on a controller) steps to the next value.
     */
    static final class Row extends LinearLayout {
        private final TextView value;
        private final TextView note;

        Row(Context context, String label) {
            super(context);
            setOrientation(VERTICAL);
            setFocusable(true);
            setClickable(true);
            setBackground(background(context, SURFACE, SURFACE_FOCUSED));
            int pad = dp(context, 16);
            setPadding(pad, dp(context, 12), pad, dp(context, 12));
            setMinimumHeight(dp(context, 52));
            setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout line = new LinearLayout(context);
            line.setOrientation(HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(context, label, 16, TEXT);
            line.addView(name, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            value = text(context, "", 16, GOLD);
            value.setGravity(Gravity.END);
            LayoutParams valueParams = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            valueParams.leftMargin = dp(context, 12);
            line.addView(value, valueParams);
            addView(line);

            note = text(context, "", 13, MUTED);
            note.setVisibility(GONE);
            addView(note);
        }

        void set(String newValue) {
            set(newValue, null);
        }

        void set(String newValue, String newNote) {
            value.setText(newValue);
            note.setText(newNote != null ? newNote : "");
            note.setVisibility(newNote != null ? VISIBLE : GONE);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.45f);
        }
    }
}
