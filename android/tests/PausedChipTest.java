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
            pauseTwiceAndResumeOverPlainDrawable(palette);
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
        Object unrelatedTag = new Object();
        kicker.setTag(R.id.paused_chip + 1, unrelatedTag);

        PausedChip.applyCoverKicker(kicker, running, palette, horizontal, vertical);
        Drawable base = kicker.getBackground();
        if (!running.contentEquals(kicker.getText())) throw new AssertionError("Running label");
        expectStyle("running", kicker, ink, Color.TRANSPARENT, horizontal, vertical);

        for (String step : new String[] {"paused", "repeated pause"}) {
            PausedChip.applyCoverKicker(kicker, CoverScreenPolicy.kicker(pane, "paused"),
                    palette, horizontal, vertical);
            if (!pausedLabel.contentEquals(kicker.getText())) throw new AssertionError("Paused label");
            expectStyle(step, kicker, paper, ink, 2 * horizontal, vertical);
            if (!(kicker.getTag(R.id.paused_chip) instanceof PausedChip)) {
                throw new AssertionError(step + " chip tag");
            }
        }

        PausedChip.applyCoverKicker(kicker, running, palette, horizontal, vertical);
        expectStyle("first refresh after resume", kicker, ink, Color.TRANSPARENT, horizontal, vertical);
        if (kicker.getBackground() != base || kicker.getTag(R.id.paused_chip) != null) {
            throw new AssertionError("Resume must restore the original drawable and clear the tag");
        }
        if (kicker.getTag(R.id.paused_chip + 1) != unrelatedTag) {
            throw new AssertionError("Unrelated keyed tag changed");
        }
    }

    private static void pauseTwiceAndResumeOverPlainDrawable(UiPalette palette) {
        TextView view = new TextView();
        Drawable plain = new Drawable();
        int inset = Space.S;
        int ink = UiPalette.argb(palette.ink());
        view.setBackground(plain);
        view.setPadding(inset, Space.XS, inset, Space.XS);
        view.setText(CoverScreenPolicy.kicker("g1", "paused"));

        for (String step : new String[] {"plain drawable paused", "plain drawable repeated pause"}) {
            PausedChip.apply(view, palette, inset);
            expectStyle(step, view, UiPalette.argb(palette.paper()), ink, 2 * inset, Space.XS);
        }

        view.setText(CoverScreenPolicy.kicker("g1", "answering"));
        PausedChip.apply(view, palette, inset);
        if (view.getBackground() != plain) throw new AssertionError("Resume plain drawable");
        if (view.getCurrentTextColor() != ink) throw new AssertionError("Resume text color");
        expectPadding("Resume", view, inset, Space.XS);
        if (view.getTag(R.id.paused_chip) != null) throw new AssertionError("Resume chip tag");
    }

    private static void expectStyle(String step, TextView view, int text, int background,
                                    int horizontal, int vertical) {
        if (view.getCurrentTextColor() != text) throw new AssertionError(step + " text color");
        if (!(view.getBackground() instanceof ColorDrawable)
                || ((ColorDrawable) view.getBackground()).getColor() != background) {
            throw new AssertionError(step + " background color");
        }
        expectPadding(step, view, horizontal, vertical);
    }

    private static void expectPadding(String step, TextView view, int horizontal, int vertical) {
        if (view.getPaddingLeft() != horizontal || view.getPaddingRight() != horizontal
                || view.getPaddingTop() != vertical || view.getPaddingBottom() != vertical) {
            throw new AssertionError(step + " padding");
        }
    }
}
