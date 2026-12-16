package com.fightnight4.volvisionmods;

import android.app.Activity;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Button remapping. Each row is one of the game's (Xbox 360) inputs; choosing
 * a row and then pressing a button on the controller makes that button act as
 * the game's input. The result is stored as pad_button_map in FNCReborn.toml,
 * where the game's controller code reads it.
 */
public class ControlsActivity extends Activity {
    // Game inputs in display order: the name used in pad_button_map, and a label.
    private static final String[][] INPUTS = {
        {"a", "A"}, {"b", "B"}, {"x", "X"}, {"y", "Y"},
        {"lb", "LB"}, {"rb", "RB"}, {"lt", "LT"}, {"rt", "RT"},
        {"back", "Back"}, {"start", "Start"}, {"ls", "Left stick click"}, {"rs", "Right stick click"},
        {"up", "D-pad up"}, {"down", "D-pad down"}, {"left", "D-pad left"}, {"right", "D-pad right"},
    };
    // What handhelds with the Nintendo button layout need: the game's A on the
    // bottom button and X on the left one, as on an Xbox pad.
    private static final String NINTENDO_LAYOUT = "a=b,b=a,x=y,y=x";

    private final Map<String, String> map = new LinkedHashMap<>();
    private final Button[] rows = new Button[INPUTS.length];
    private TextView hint;
    private int listeningRow = -1;
    // Whether a trigger or D-pad axis is held right now, tracked all the time:
    // one that is already held when listening starts has to be released
    // first, or it would be picked up immediately.
    private boolean axisHeld;
    private boolean axisArmed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        parse(GameSettings.getText(this, GameSettings.BUTTON_MAP));

        LinearLayout column = Ui.page(this);
        Ui.header(this, column, "Controls", "Which controller button acts as which game button");
        hint = Ui.card(this, column);

        Ui.section(this, column, "Layout");

        addButton(column, "Xbox layout (default)", () -> {
            map.clear();
            save();
        });
        addButton(column, "Nintendo layout (swap A/B and X/Y)", () -> {
            parse(NINTENDO_LAYOUT);
            save();
        });
        Ui.section(this, column, "Buttons");
        for (int i = 0; i < INPUTS.length; i++) {
            final int row = i;
            rows[i] = addButton(column, "", () -> {
                listeningRow = row;
                axisArmed = !axisHeld;
                refresh();
            });
        }
        Ui.section(this, column, " ");
        Ui.button(this, column, "Done", true, v -> finish());
        refresh();
    }

    private Button addButton(LinearLayout parent, String label, Runnable action) {
        return Ui.button(this, parent, label, false, v -> action.run());
    }

    private void parse(String text) {
        map.clear();
        for (String pair : text.split(",")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && label(pair.substring(0, equals)) != null
                    && label(pair.substring(equals + 1)) != null) {
                map.put(pair.substring(0, equals), pair.substring(equals + 1));
            }
        }
    }

    private static String label(String name) {
        for (String[] input : INPUTS) {
            if (input[0].equals(name)) {
                return input[1];
            }
        }
        return null;
    }

    private void refresh() {
        for (int i = 0; i < INPUTS.length; i++) {
            String physical = map.getOrDefault(INPUTS[i][0], INPUTS[i][0]);
            rows[i].setText(i == listeningRow
                    ? "Game " + INPUTS[i][1] + ": press a button..."
                    : "Game " + INPUTS[i][1] + ": controller " + label(physical));
        }
        hint.setText(listeningRow >= 0
                ? "Press the controller button that should act as " + INPUTS[listeningRow][1]
                        + ". Touch the screen to cancel."
                : "Choose a game button, then press the controller button to use for it.");
    }

    private void save() {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (!entry.getKey().equals(entry.getValue())) {
                text.append(text.length() > 0 ? "," : "").append(entry.getKey()).append('=')
                        .append(entry.getValue());
            }
        }
        try {
            GameSettings.setText(this, GameSettings.BUTTON_MAP, text.toString());
        } catch (IOException e) {
            hint.setText(e.getMessage() != null ? e.getMessage() : e.toString());
            return;
        }
        refresh();
    }

    private void assign(String physical) {
        map.put(INPUTS[listeningRow][0], physical);
        listeningRow = -1;
        save();
    }

    private static String nameForKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: return "a";
            case KeyEvent.KEYCODE_BUTTON_B: return "b";
            case KeyEvent.KEYCODE_BUTTON_X: return "x";
            case KeyEvent.KEYCODE_BUTTON_Y: return "y";
            case KeyEvent.KEYCODE_BUTTON_L1: return "lb";
            case KeyEvent.KEYCODE_BUTTON_R1: return "rb";
            case KeyEvent.KEYCODE_BUTTON_L2: return "lt";
            case KeyEvent.KEYCODE_BUTTON_R2: return "rt";
            case KeyEvent.KEYCODE_BUTTON_SELECT: return "back";
            case KeyEvent.KEYCODE_BUTTON_START: return "start";
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return "ls";
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return "rs";
            case KeyEvent.KEYCODE_DPAD_UP: return "up";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "down";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "left";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "right";
            default: return null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (listeningRow < 0) {
            return super.dispatchKeyEvent(event);
        }
        String name = nameForKey(event.getKeyCode());
        if (name == null) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            assign(name);
        }
        return true;
    }

    // Triggers, and the D-pad on many controllers, arrive as axes, not keys.
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) == 0) {
            return super.dispatchGenericMotionEvent(event);
        }
        float left = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_BRAKE));
        float right = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                event.getAxisValue(MotionEvent.AXIS_GAS));
        float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
        float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
        String name = left > 0.5f ? "lt" : right > 0.5f ? "rt" : hatY < -0.5f ? "up"
                : hatY > 0.5f ? "down" : hatX < -0.5f ? "left" : hatX > 0.5f ? "right" : null;
        axisHeld = name != null;
        if (listeningRow < 0) {
            return super.dispatchGenericMotionEvent(event);
        }
        if (name == null) {
            axisArmed = true;
        } else if (axisArmed) {
            assign(name);
        }
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (listeningRow >= 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            listeningRow = -1;
            refresh();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }
}
