package os.opos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.content.res.Resources;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Collapsed serif masthead with right-aligned state and labeled phone heat. */
final class OneLineMasthead extends LinearLayout {
    OneLineMasthead(Context context, String status, String device, String temperature,
            UiPalette palette, float fontScale) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(dp(OneLineMastheadPolicy.heightDp(fontScale)));
        TextView title = new TextView(context);
        title.setText("OPOS GPU Link");
        title.setTextColor(Color.parseColor(palette.ink()));
        title.setTextSize(TypeConfig.header().size(fontScale >= 1.5f));
        Resources resources = context.getResources();
        title.setTypeface(resources.getFont(R.font.newsreader_72pt_semibold));
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        TextView contextText = new TextView(context);
        String state = status == null ? "" : status.trim();
        contextText.setText((state.isEmpty() ? "" : state + "  ")
                + OneLineMastheadPolicy.heat(device, temperature));
        contextText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        contextText.setTextColor(Color.parseColor(palette.ink()));
        contextText.setTextSize(TypeConfig.subheader().size(fontScale >= 1.5f));
        contextText.setMaxLines(2);
        contextText.setSingleLine(false);
        contextText.setContentDescription((state.isEmpty() ? "" : state + ". ")
                + device + " " + temperature);
        contextText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.25f));
        addView(contextText, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        setContentDescription("OPOS GPU Link. " + contextText.getContentDescription());
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
