package os.opos.launcher;

import android.widget.Button;

public final class FlatButtonStyleTest {
    public static void main(String[] args) {
        Button button = new Button();
        button.setElevation(8);
        button.setTranslationZ(4);

        FlatButtonStyle.apply(button);

        if (button.getStateListAnimator() != null
                || button.getElevation() != 0
                || button.getTranslationZ() != 0) {
            throw new AssertionError("Flat button retained shadow state");
        }
    }
}
