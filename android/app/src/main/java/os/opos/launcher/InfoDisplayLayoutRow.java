package os.opos.launcher;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the Display layout choice row for phase B to place in InfoPageBuilder. */
final class InfoDisplayLayoutRow {
    interface Listener { void onLayoutChoice(LayoutChoice choice); }

    private InfoDisplayLayoutRow() {}

    static LinearLayout build(Context context, LayoutChoice selected, int ink, int paper,
                              int textSizeSp, Listener listener) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setContentDescription("Display layout");
        for (LayoutChoice choice : LayoutChoice.values()) {
            boolean active = choice == selected;
            TextView option = new TextView(context);
            option.setText(choice.label);
            option.setTextSize(textSizeSp);
            option.setGravity(Gravity.CENTER);
            option.setPadding(dp(context, Space.M), dp(context, Space.S),
                    dp(context, Space.M), dp(context, Space.S));
            option.setMinHeight(dp(context, 48));
            option.setTextColor(active ? paper : ink);
            option.setBackgroundColor(active ? ink : paper);
            option.setContentDescription(choice.label + (active ? ", selected" : ""));
            option.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            option.setClickable(true);
            option.setFocusable(true);
            option.setOnClickListener(view -> {
                if (listener != null) listener.onLayoutChoice(choice);
            });
            row.addView(option, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
