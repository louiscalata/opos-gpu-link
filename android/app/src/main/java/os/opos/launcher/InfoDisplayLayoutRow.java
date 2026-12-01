package os.opos.launcher;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the Display layout choices. */
final class InfoDisplayLayoutRow {
    interface Listener { void onLayoutChoice(LayoutChoice choice); }

    private InfoDisplayLayoutRow() {}

    static LinearLayout build(Context context, LayoutChoice selected, int ink, int textSizeSp, Listener listener) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        TextView[] options = new TextView[LayoutChoice.values().length];
        LayoutChoice[] current = {selected == null ? LayoutChoice.FRONT_PAGE : selected};
        int index = 0;
        for (LayoutChoice choice : LayoutChoice.values()) {
            TextView option = new TextView(context);
            options[index++] = option;
            option.setTypeface(context.getResources().getFont(R.font.noto_serif_regular));
            option.setTextSize(textSizeSp);
            option.setGravity(Gravity.CENTER_VERTICAL);
            option.setPadding(dp(context, Space.M), dp(context, Space.S),
                    dp(context, Space.M), dp(context, Space.S));
            option.setMinHeight(dp(context, 48));
            option.setMinimumHeight(dp(context, 48));
            updateOption(option, choice, current[0], ink, context);
            option.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            option.setClickable(true);
            option.setFocusable(true);
            option.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(host.isSelected());
                }
            });
            option.setOnClickListener(view -> {
                current[0] = choice;
                for (int i = 0; i < options.length; i++) {
                    updateOption(options[i], LayoutChoice.values()[i], current[0], ink, context);
                }
                if (listener != null) listener.onLayoutChoice(choice);
            });
            row.addView(option, new LinearLayout.LayoutParams(-1, -2));
        }
        return row;
    }

    private static void updateOption(TextView option, LayoutChoice choice,
                                     LayoutChoice selected, int ink, Context context) {
        boolean active = choice == selected;
        String label = choice == LayoutChoice.MIXED
                ? context.getString(R.string.layout_mixed) : choice.label;
        int description;
        switch (choice) {
            case BUS: description = R.string.layout_bus_description; break;
            case MIXED: description = R.string.layout_mixed_description; break;
            default: description = R.string.layout_front_description; break;
        }
        String detail = context.getString(description);
        option.setText((active ? "◉  " : "○  ") + label + "\n" + detail);
        option.setContentDescription(label + ". " + detail);
        option.setTextColor(ink);
        option.setSelected(active);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
