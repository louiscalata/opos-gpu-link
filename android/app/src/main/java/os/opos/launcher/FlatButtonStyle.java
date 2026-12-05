package os.opos.launcher;

import android.widget.Button;

/** Removes the platform button shadow from flat redesign controls. */
final class FlatButtonStyle {
    private FlatButtonStyle() {}

    static void apply(Button button) {
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setTranslationZ(0);
    }
}
