package os.opos.launcher;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

public final class PausedChipTest {
    public static void main(String[] args) {
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            pauseAndResume(palette, "g1", "Computer GPU · PAUSED");
            pauseAndResume(palette, "m1", "PHONE · PAUSED");
        }
        System.out.println("PausedChipTest: OK");
    }

    private static void pauseAndResume(UiPalette palette, String pane, String pausedLabel) {
        TextView kicker = new TextView();
        String running = CoverScreenPolicy.kicker(pane, "answering");
        int horizontal = Space.S;
        int vertical = Space.XS;
        int ink = UiPalette.argb(palette.ink());
        int paper = UiPalette.argb(palette.paper());

        kicker.setText(running);
        PausedChip.applyCoverKicker(kicker, palette, horizontal, vertical);
        Drawable base = kicker.getBackground();
        expectStyle("running", kicker, ink, Color.TRANSPARENT, horizontal, vertical);

        kicker.setText(CoverScreenPolicy.kicker(pane, "paused"));
        if (!pausedLabel.contentEquals(kicker.getText())) throw new AssertionError("Paused label");
        for (String step : new String[] {"paused", "repeated pause"}) {
            PausedChip.applyCoverKicker(kicker, palette, horizontal, vertical);
            expectStyle(step, kicker, paper, ink, 2 * horizontal, vertical);
        }

        kicker.setText(running);
        PausedChip.applyCoverKicker(kicker, palette, horizontal, vertical);
        expectStyle("first refresh after resume", kicker, ink, Color.TRANSPARENT, horizontal, vertical);
        if (kicker.getBackground() != base || kicker.getTag(R.id.paused_chip) != null) {
            throw new AssertionError("Resume must restore the original drawable and clear the tag");
        }
    }

    private static void expectStyle(String step, TextView view, int text, int background,
                                    int horizontal, int vertical) {
        if (view.getCurrentTextColor() != text) throw new AssertionError(step + " text color");
        if (!(view.getBackground() instanceof ColorDrawable)
                || ((ColorDrawable) view.getBackground()).getColor() != background) {
            throw new AssertionError(step + " background color");
        }
        if (view.getPaddingLeft() != horizontal || view.getPaddingRight() != horizontal
                || view.getPaddingTop() != vertical || view.getPaddingBottom() != vertical) {
            throw new AssertionError(step + " padding");
        }
    }
}
