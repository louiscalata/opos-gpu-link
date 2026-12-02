package os.opos.launcher;

import android.graphics.Typeface;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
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
                if (typography.readerEnabled()) apply(root, true);
            });
        }
        if (typography.readerEnabled()) apply(root);
    }

    void restore() {
        originals.forEach((view, style) -> style.restore(view));
        originals.clear();
    }

    void apply(View root) {
        apply(root, false);
    }

    private void apply(View root, boolean visibleOnly) {
        if (visibleOnly && root.getVisibility() == View.GONE) return;
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if (text.getParent() instanceof ScoreboardView) return;
            Style style = originals.computeIfAbsent(text, Style::new);
            style.apply(text, typography);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) apply(group.getChildAt(i), visibleOnly);
        }
    }

    private static final class Style {
        private Typeface face;
        private Typeface appliedFace;
        private float tracking, extra, multiplier, appliedExtra, appliedTracking, appliedTextSize;
        private boolean appliedLeading;
        private int gravity, alignment, justification, appliedGravity, appliedAlignment;
        private boolean allCaps;
        private boolean applied;

        Style(TextView text) {
            capture(text);
        }

        private void capture(TextView text) {
            if (!applied || text.getTypeface() != appliedFace) face = text.getTypeface();
            if (!applied || text.getLetterSpacing() != appliedTracking) {
                tracking = text.getLetterSpacing();
            }
            if (!appliedLeading || text.getLineSpacingExtra() != appliedExtra
                    || text.getLineSpacingMultiplier() != 1f) {
                extra = text.getLineSpacingExtra();
                multiplier = text.getLineSpacingMultiplier();
            }
            if (!applied || text.getGravity() != appliedGravity) gravity = text.getGravity();
            if (!applied || text.getTextAlignment() != appliedAlignment) {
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
            boolean masthead = text.getParent() instanceof OneLineMasthead;
            boolean label = masthead || text.getParent() instanceof ThumbBar || text instanceof Button
                    || text.getTag(R.id.reader_label) != null || text.isAccessibilityHeading() || allCaps;
            appliedTracking = label ? TypeConfig.READER_LABEL_TRACKING : TypeConfig.READER_BODY_TRACKING;
            if (text.getLetterSpacing() != appliedTracking) text.setLetterSpacing(appliedTracking);
            if (masthead) ((OneLineMasthead) text.getParent()).setReaderMode(true);
            if (text.getAutoSizeTextType() == TextView.AUTO_SIZE_TEXT_TYPE_NONE) {
                float textSize = text.getTextSize();
                if (!appliedLeading || appliedFace != next || appliedTextSize != textSize) {
                    int lineHeight = Math.round(textSize * TypeConfig.READER_LEADING);
                    appliedExtra = lineHeight - text.getPaint().getFontMetricsInt(null);
                    appliedTextSize = textSize;
                }
                if (text.getLineSpacingExtra() != appliedExtra || text.getLineSpacingMultiplier() != 1f) {
                    text.setLineSpacing(appliedExtra, 1f);
                }
                appliedLeading = true;
            } else if (appliedLeading) {
                text.setLineSpacing(extra, multiplier);
                appliedLeading = false;
            }
            if (text.isAllCaps()) text.setAllCaps(TypeConfig.allCaps(true, allCaps));
            boolean centered = (gravity & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
                    == Gravity.CENTER_HORIZONTAL || alignment == View.TEXT_ALIGNMENT_CENTER;
            appliedGravity = centered || masthead ? gravity
                    : (gravity & ~Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) | Gravity.LEFT;
            appliedAlignment = centered || masthead ? alignment : View.TEXT_ALIGNMENT_GRAVITY;
            if (text.getGravity() != appliedGravity) text.setGravity(appliedGravity);
            if (text.getTextAlignment() != appliedAlignment) text.setTextAlignment(appliedAlignment);
            if (text.getJustificationMode() != Layout.JUSTIFICATION_MODE_NONE) {
                text.setJustificationMode(Layout.JUSTIFICATION_MODE_NONE);
            }
            appliedFace = next;
            applied = true;
        }

        void restore(TextView text) {
            capture(text);
            if (text.getParent() instanceof OneLineMasthead) {
                ((OneLineMasthead) text.getParent()).setReaderMode(false);
            }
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
