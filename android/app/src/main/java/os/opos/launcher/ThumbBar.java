package os.opos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Monochrome Ask, Notes and Info navigation for the bottom edge. */
final class ThumbBar extends LinearLayout {
    interface OnDestinationSelectedListener {
        void onDestinationSelected(ThumbBarPolicy.Destination destination);
    }

    private final TextView[] items = new TextView[ThumbBarPolicy.Destination.values().length];
    private UiPalette palette;
    private ThumbBarPolicy.Destination selected;
    private OnDestinationSelectedListener listener;

    ThumbBar(Context context, UiPalette palette, float fontScale,
            ThumbBarPolicy.Destination selected) {
        super(context);
        this.palette = palette == null ? new UiPalette(UiPalette.Theme.DARK) : palette;
        this.selected = selected == null ? ThumbBarPolicy.Destination.ASK : selected;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setBackgroundColor(Color.parseColor(this.palette.paper()));
        setMinimumHeight(dp(ThumbBarPolicy.heightDp(fontScale)));
        for (ThumbBarPolicy.Destination destination : ThumbBarPolicy.Destination.values()) {
            addItem(destination, fontScale);
        }
        refreshSelection();
    }

    void setOnDestinationSelectedListener(OnDestinationSelectedListener callback) {
        listener = callback;
    }

    void setSelectedDestination(ThumbBarPolicy.Destination destination) {
        if (destination == null) return;
        selected = destination;
        refreshSelection();
    }

    void updatePalette(UiPalette value) {
        if (value == null) return;
        palette = value;
        setBackgroundColor(Color.parseColor(palette.paper()));
        refreshSelection();
    }

    void updateFontScale(float fontScale) {
        int height = ThumbBarPolicy.heightDp(fontScale);
        setMinimumHeight(dp(height));
        int target = dp(ThumbBarPolicy.touchTargetDp(height));
        for (TextView item : items) {
            if (item == null) continue;
            item.setTextSize(TypeConfig.body().size(fontScale >= 1.5f));
            item.setMinHeight(target);
        }
    }

    private void addItem(final ThumbBarPolicy.Destination destination, float fontScale) {
        final TextView item = new TextView(getContext());
        item.setText(ThumbBarPolicy.label(destination));
        item.setGravity(Gravity.CENTER);
        item.setTextSize(TypeConfig.body().size(fontScale >= 1.5f));
        item.setTypeface(DesignTokens.active != null ? getResources().getFont(R.font.inter_medium)
                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int target = ThumbBarPolicy.touchTargetDp(ThumbBarPolicy.heightDp(fontScale));
        item.setMinHeight(dp(target));
        item.setMinimumWidth(dp(ThumbBarPolicy.MIN_TOUCH_TARGET_DP));
        item.setPadding(dp(8), dp(4), dp(8), dp(4));
        item.setFocusable(true);
        item.setClickable(true);
        item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
                info.setSelected(host.isSelected());
            }
        });
        item.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View view) {
                setSelectedDestination(destination);
                if (listener != null) listener.onDestinationSelected(destination);
            }
        });
        items[destination.ordinal()] = item;
        addView(item, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
    }

    private void refreshSelection() {
        for (ThumbBarPolicy.Destination destination : ThumbBarPolicy.Destination.values()) {
            TextView item = items[destination.ordinal()];
            if (item == null) continue;
            boolean active = destination == selected;
            item.setBackgroundColor(Color.parseColor(this.palette.selectionFill(active)));
            item.setTextColor(Color.parseColor(this.palette.selectionText(active)));
            item.setSelected(active);
            item.setContentDescription(ThumbBarPolicy.label(destination));
            item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
