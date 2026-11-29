package os.opos.launcher;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

final class PausedChip {
    private final int left, top, right, bottom;
    private final Drawable background;

    static void applyCoverKicker(TextView view, String label, UiPalette palette,
                                 int horizontal, int vertical) {
        if (!label.contentEquals(view.getText())) view.setText(label);
        if (view.getTag(R.id.paused_chip) == null) {
            view.setBackgroundColor(Color.TRANSPARENT);
            view.setPadding(horizontal, vertical, horizontal, vertical);
        }
        apply(view, palette, horizontal);
    }

    static void apply(TextView view, UiPalette palette, int inset) {
        UiPalette.Tone tone = UiPalette.tone(view.getText());
        boolean paused = tone == UiPalette.Tone.PAUSED;
        PausedChip saved = (PausedChip) view.getTag(R.id.paused_chip);
        if (paused && saved == null) {
            view.setTag(R.id.paused_chip, new PausedChip(view));
            view.setPadding(view.getPaddingLeft() + inset, view.getPaddingTop(),
                    view.getPaddingRight() + inset, view.getPaddingBottom());
        } else if (!paused && saved != null) {
            saved.restore(view);
            view.setTag(R.id.paused_chip, null);
        }
        if (paused) {
            int ink = UiPalette.argb(palette.ink());
            if (!(view.getBackground() instanceof ColorDrawable)
                    || ((ColorDrawable) view.getBackground()).getColor() != ink) {
                // setBackgroundColor would recolor the saved ColorDrawable in place.
                view.setBackground(new ColorDrawable(ink));
            }
        }
        // The PAUSED tone color is ink, which would vanish on the ink chip.
        view.setTextColor(UiPalette.argb(paused ? palette.paper() : palette.colorForTone(tone)));
    }

    private PausedChip(TextView view) {
        left = view.getPaddingLeft();
        top = view.getPaddingTop();
        right = view.getPaddingRight();
        bottom = view.getPaddingBottom();
        background = view.getBackground();
    }

    private void restore(TextView view) {
        // A drawable can reset padding when installed.
        view.setBackground(background);
        view.setPadding(left, top, right, bottom);
    }
}
