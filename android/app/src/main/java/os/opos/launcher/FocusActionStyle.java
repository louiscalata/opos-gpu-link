package os.opos.launcher;

import android.widget.Button;

final class FocusActionStyle {
    interface Styles {
        void primary(Button button);
        void outline(Button button);
        void composer(Button button, boolean primary);
    }

    private FocusActionStyle() {}

    static void apply(boolean lookActive, boolean stopMode, Button button, Styles styles) {
        if (lookActive) styles.composer(button, !stopMode);
        else if (stopMode) styles.outline(button);
        else styles.primary(button);
    }
}
