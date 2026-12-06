package os.opos.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;

/** Builds the Display layout choices. */
final class InfoDisplayLayoutRow {
    interface Listener { void onLayoutChoice(LayoutChoice choice); }

    private InfoDisplayLayoutRow() {}

    static LinearLayout build(Context context, LayoutChoice selected, int ink, int paper, int rule, int textSizeSp, Listener listener) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        RadioRow[] options = new RadioRow[LayoutChoice.values().length];
        LayoutChoice[] current = {selected == null ? LayoutChoice.FRONT_PAGE : selected};
        int index = 0;
        for (LayoutChoice choice : LayoutChoice.values()) {
            RadioRow option = radioRow(context, "", ink, paper, rule, textSizeSp, 48);
            options[index++] = option;
            option.setTypeface(context.getResources().getFont(DesignTokens.active != null
                    ? R.font.inter_regular : R.font.noto_serif_regular));
            updateOption(option, choice, current[0], context);
            option.setOnClickListener(view -> {
                current[0] = choice;
                for (int i = 0; i < options.length; i++) {
                    updateOption(options[i], LayoutChoice.values()[i], current[0], context);
                }
                if (listener != null) listener.onLayoutChoice(choice);
            });
            row.addView(option, new LinearLayout.LayoutParams(-1, -2));
        }
        return row;
    }

    private static void updateOption(RadioRow option, LayoutChoice choice,
                                     LayoutChoice selected, Context context) {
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
        option.setText(label + "\n" + detail);
        option.setContentDescription(label + ". " + detail);
        select(option, active);
    }

    static RadioRow radioRow(Context context, String title, int ink, int paper, int rule,
                             int textSizeSp, int minHeightDp) {
        RadioRow row = new RadioRow(context);
        row.setText(title);
        row.setAllCaps(false);
        row.setSingleLine(false);
        row.setTextSize(textSizeSp);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, Space.M), dp(context, Space.S),
                dp(context, Space.M), dp(context, Space.S));
        row.setMinHeight(dp(context, minHeightDp));
        row.setMinimumHeight(dp(context, minHeightDp));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setFocusable(true);
        tint(row, ink, paper, rule);
        return row;
    }

    static void select(RadioButton option, boolean selected) {
        option.setChecked(selected);
    }

    static void tint(RadioRow row, int ink, int paper, int rule) {
        row.setTextColor(ink);
        row.setButtonTintList(ColorStateList.valueOf(ink));
        int px = Math.max(1, dp(row.getContext(), 1));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},
                InfoPageBuilder.outline(paper, ink, px * 3));
        background.addState(new int[]{android.R.attr.state_focused},
                InfoPageBuilder.outline(paper, ink, px * 3));
        background.addState(new int[]{android.R.attr.state_checked},
                InfoPageBuilder.outline(paper, ink, px * 2));
        background.addState(new int[0], InfoPageBuilder.outline(paper, rule, px));
        row.setBackground(background);
    }

    static final class RadioRow extends RadioButton {
        RadioRow(Context context) { super(context); }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
