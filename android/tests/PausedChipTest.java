package os.opos.launcher;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

public final class PausedChipTest {
    public static void main(String[] args) {
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            if (!palette.ink().equals(palette.colorForTone(UiPalette.Tone.PAUSED))) {
                throw new AssertionError("PAUSED tone color is ink");
            }
            pauseAndResume(palette, "g1", "Computer GPU · PAUSED");
            pauseAndResume(palette, "m1", "PHONE · PAUSED");
            pauseAndResumeOverPlainDrawable(palette);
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
        int answering = UiPalette.argb(palette.colorForTone(UiPalette.tone(running)));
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
        expectStyle("first refresh after resume", kicker, answering, Color.TRANSPARENT,
                horizontal, vertical);
        if (kicker.getBackground() != base || kicker.getTag(R.id.paused_chip) != null) {
            throw new AssertionError("Resume must restore the original drawable and clear the tag");
        }
        if (kicker.getTag(R.id.paused_chip + 1) != unrelatedTag) {
            throw new AssertionError("Unrelated keyed tag changed");
        }
    }

    private static final class PlainDrawable extends Drawable {}

    private static void pauseAndResumeOverPlainDrawable(UiPalette palette) {
        TextView view = new TextView();
        Drawable plain = new PlainDrawable();
        int inset = Space.S;
        String running = CoverScreenPolicy.kicker("g1", "answering");
        view.setBackground(plain);
        view.setPadding(1, 2, 3, 4);
        view.setText(CoverScreenPolicy.kicker("g1", "paused"));

        PausedChip.apply(view, palette, inset);
        expectColors("plain drawable paused", view, UiPalette.argb(palette.paper()),
                UiPalette.argb(palette.ink()));
        expectPadding("plain drawable paused", view, 1 + inset, 2, 3 + inset, 4);

        view.setText(running);
        PausedChip.apply(view, palette, inset);
        if (view.getBackground() != plain) throw new AssertionError("Resume plain drawable");
        if (view.getCurrentTextColor()
                != UiPalette.argb(palette.colorForTone(UiPalette.tone(running)))) {
            throw new AssertionError("Resume text color");
        }
        expectPadding("Resume", view, 1, 2, 3, 4);
        if (view.getTag(R.id.paused_chip) != null) throw new AssertionError("Resume chip tag");
    }

    private static void expectStyle(String step, TextView view, int text, int background,
                                    int horizontal, int vertical) {
        expectColors(step, view, text, background);
        expectPadding(step, view, horizontal, vertical, horizontal, vertical);
    }

    private static void expectColors(String step, TextView view, int text, int background) {
        if (view.getCurrentTextColor() != text) throw new AssertionError(step + " text color");
        if (!(view.getBackground() instanceof ColorDrawable)
                || ((ColorDrawable) view.getBackground()).getColor() != background) {
            throw new AssertionError(step + " background color");
        }
    }

    private static void expectPadding(String step, TextView view, int left, int top,
                                      int right, int bottom) {
        if (view.getPaddingLeft() != left || view.getPaddingTop() != top
                || view.getPaddingRight() != right || view.getPaddingBottom() != bottom) {
            throw new AssertionError(step + " padding");
        }
    }
}
