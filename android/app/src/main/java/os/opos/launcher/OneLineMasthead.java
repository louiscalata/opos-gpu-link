package os.opos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.content.res.Resources;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Collapsed serif masthead with right-aligned state and labeled phone heat. */
final class OneLineMasthead extends LinearLayout {
    private final TextView title;
    private final TextView contextText;
    private final int titleMaxLines, contextMaxLines;
    private float fontScale;
    private boolean compactReaderTitle;

    OneLineMasthead(Context context, String status, String device, String temperature,
            UiPalette palette, float fontScale) {
        super(context);
        this.fontScale = fontScale;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(dp(OneLineMastheadPolicy.heightDp(fontScale)));
        title = new TextView(context);
        title.setText("OPOS GPU Link");
        title.setTextColor(Color.parseColor(palette.ink()));
        title.setTextSize(TypeConfig.header().size(fontScale >= 1.5f));
        Resources resources = context.getResources();
        title.setTypeface(resources.getFont(DesignTokens.active != null
                ? R.font.inter_semibold : R.font.source_serif_subhead_semibold));
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        contextText = new TextView(context);
        contextText.setTypeface(resources.getFont(DesignTokens.active != null
                ? R.font.inter_regular : R.font.noto_serif_regular));
        updateStatus(status, device, temperature);
        contextText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        contextText.setTextColor(Color.parseColor(palette.ink()));
        contextText.setTextSize(TypeConfig.subheader().size(fontScale >= 1.5f));
        contextText.setSingleLine(false);
        contextText.setMaxLines(2);
        titleMaxLines = title.getMaxLines();
        contextMaxLines = contextText.getMaxLines();
        contextText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.25f));
        addView(contextText, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void updateStyle(UiPalette palette, float fontScale) {
        this.fontScale = fontScale;
        setMinimumHeight(dp(OneLineMastheadPolicy.heightDp(fontScale)));
        if (!compactReaderTitle) title.setTextSize(TypeConfig.header().size(fontScale >= 1.5f));
        title.setTextColor(Color.parseColor(palette.ink()));
        contextText.setTextSize(TypeConfig.subheader().size(fontScale >= 1.5f));
        contextText.setTextColor(Color.parseColor(palette.ink()));
    }

    void setReaderMode(boolean enabled) {
        boolean compact = enabled && fontScale <= 0.8f;
        int lines = compact ? 1 : enabled && fontScale >= 1.5f ? Integer.MAX_VALUE : titleMaxLines;
        if (title.getMaxLines() != lines) title.setMaxLines(lines);
        int contextLines = enabled ? Integer.MAX_VALUE : contextMaxLines;
        if (contextText.getMaxLines() != contextLines) contextText.setMaxLines(contextLines);
        if (compactReaderTitle == compact) return;
        compactReaderTitle = compact;
        if (compact) {
            title.setAutoSizeTextTypeUniformWithConfiguration(
                    TypeConfig.subheader().size(false), TypeConfig.header().size(false),
                    1, TypedValue.COMPLEX_UNIT_SP);
        } else {
            title.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            title.setTextSize(TypeConfig.header().size(fontScale >= 1.5f));
        }
    }

    void updateStatus(String status, String device, String temperature) {
        String state = status == null ? "" : status.trim();
        contextText.setText((state.isEmpty() ? "" : state + "  ")
                + OneLineMastheadPolicy.heat(device, temperature));
        contextText.setContentDescription((state.isEmpty() ? "" : state + ". ")
                + device + (temperature == null || temperature.isEmpty() ? "" : " " + temperature));
        setContentDescription("OPOS GPU Link. " + contextText.getContentDescription());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
