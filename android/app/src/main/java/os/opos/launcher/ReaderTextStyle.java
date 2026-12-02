package os.opos.launcher;

import android.graphics.Typeface;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.WeakHashMap;

/** Applies the reader treatment to framework widgets and to dynamically added rows. */
final class ReaderTextStyle {
    private final Typography typography;
    private final WeakHashMap<TextView, Style> originals = new WeakHashMap<>();

    ReaderTextStyle(Typography typography) {
        this.typography = typography;
    }

    void watch(View root) {
        if (root.getTag(R.id.reader_style_root) == null) {
            root.setTag(R.id.reader_style_root, Boolean.TRUE);
            root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                if (typography.readerEnabled()) apply(root);
            });
        }
        if (typography.readerEnabled()) apply(root);
    }

    void restore() {
        originals.forEach((view, style) -> style.restore(view));
        originals.clear();
    }

    void apply(View root) {
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if (text.getParent() instanceof ScoreboardView) return;
            Style style = originals.computeIfAbsent(text, Style::new);
            style.apply(text, typography);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) apply(group.getChildAt(i));
        }
    }

    private static final class Style {
        private Typeface face;
        private Typeface appliedFace;
        private float tracking, extra, multiplier, appliedExtra;
        private int gravity, alignment, justification;
        private boolean allCaps;
        private boolean applied;

        Style(TextView text) {
            capture(text);
        }

        private void capture(TextView text) {
            if (!applied || text.getTypeface() != appliedFace) face = text.getTypeface();
            if (!applied || text.getLetterSpacing() != TypeConfig.READER_TRACKING) {
                tracking = text.getLetterSpacing();
            }
            if (!applied || text.getLineSpacingExtra() != appliedExtra
                    || text.getLineSpacingMultiplier() != 1f) {
                extra = text.getLineSpacingExtra();
                multiplier = text.getLineSpacingMultiplier();
            }
            if (!applied || (text.getGravity() & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
                    != Gravity.LEFT) gravity = text.getGravity();
            if (!applied || text.getTextAlignment() != View.TEXT_ALIGNMENT_GRAVITY) {
                alignment = text.getTextAlignment();
            }
            if (!applied || text.getJustificationMode() != Layout.JUSTIFICATION_MODE_NONE) {
                justification = text.getJustificationMode();
            }
            if (!applied || text.isAllCaps()) allCaps = text.isAllCaps();
        }

        void apply(TextView text, Typography typography) {
            capture(text);
            Typeface next = text.getTag(R.id.reader_metric) != null
                    || text.getId() == R.id.pairing_code
                    ? typography.metrics : typography.readerTypeface(face);
            if (text.getTypeface() != next) text.setTypeface(next);
            if (text.getLetterSpacing() != TypeConfig.READER_TRACKING) {
                text.setLetterSpacing(TypeConfig.READER_TRACKING);
            }
            int lineHeight = Math.round(text.getTextSize() * TypeConfig.READER_LEADING);
            float lineExtra = lineHeight - text.getPaint().getFontMetricsInt(null);
            if (text.getLineSpacingExtra() != lineExtra || text.getLineSpacingMultiplier() != 1f) {
                text.setLineSpacing(lineExtra, 1f);
            }
            if (text.isAllCaps()) text.setAllCaps(TypeConfig.allCaps(true, allCaps));
            int left = (text.getGravity() & ~Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) | Gravity.LEFT;
            if (text.getGravity() != left) text.setGravity(left);
            if (text.getTextAlignment() != View.TEXT_ALIGNMENT_GRAVITY) {
                text.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            }
            if (text.getJustificationMode() != Layout.JUSTIFICATION_MODE_NONE) {
                text.setJustificationMode(Layout.JUSTIFICATION_MODE_NONE);
            }
            appliedFace = next;
            appliedExtra = text.getLineSpacingExtra();
            applied = true;
        }

        void restore(TextView text) {
            capture(text);
            text.setTypeface(face);
            text.setLetterSpacing(tracking);
            text.setLineSpacing(extra, multiplier);
            text.setGravity(gravity);
            text.setTextAlignment(alignment);
            text.setJustificationMode(justification);
            if (allCaps) text.setAllCaps(true);
        }
    }
}
