package os.opos.launcher;

import android.widget.Button;

public final class FocusActionStyleTest {
    private static final int DEFAULT_PRIMARY = 1;
    private static final int DEFAULT_OUTLINE = 2;
    private static final int COMPOSER_PRIMARY = 3;
    private static final int COMPOSER_OUTLINE = 4;

    public static void main(String[] args) {
        check(false, false, DEFAULT_PRIMARY, false);
        check(false, true, DEFAULT_OUTLINE, false);
        check(true, false, COMPOSER_PRIMARY, true);
        check(true, true, COMPOSER_OUTLINE, true);
    }

    private static void check(boolean lookActive, boolean stopMode, int expectedStyle,
                              boolean expectedFlat) {
        Button button = new Button();
        button.setElevation(8);
        button.setTranslationZ(4);
        FocusActionStyle.apply(lookActive, stopMode, button, new FocusActionStyle.Styles() {
            @Override public void primary(Button target) { target.setTag(0, DEFAULT_PRIMARY); }
            @Override public void outline(Button target) { target.setTag(0, DEFAULT_OUTLINE); }
            @Override public void composer(Button target, boolean primary) {
                target.setTag(0, primary ? COMPOSER_PRIMARY : COMPOSER_OUTLINE);
                FlatButtonStyle.apply(target);
            }
        });

        if (!Integer.valueOf(expectedStyle).equals(button.getTag(0))) {
            throw new AssertionError("Unexpected focus button style for look=" + lookActive
                    + ", stop=" + stopMode);
        }
        boolean flat = button.getElevation() == 0 && button.getTranslationZ() == 0
                && button.getStateListAnimator() == null;
        if (flat != expectedFlat) {
            throw new AssertionError("Unexpected FlatButtonStyle application for look="
                    + lookActive + ", stop=" + stopMode);
        }
    }
}
