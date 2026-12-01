package os.opos.launcher;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the grouped Info content into a caller-owned vertical container. */
final class InfoPageBuilder {
    private InfoPageBuilder() {}

    static void build(Context context, LinearLayout container,
                      java.util.List<InfoSections.Section> sections,
                      Typography typography, int ink, int muted, int rule) {
        for (InfoSections.Section section : sections) {
            TextView heading = text(context, section.title, ink, typography.headingSp());
            typography.headline(heading, typography.headingSp());
            heading.setPadding(0, dp(context, 20), 0, dp(context, 8));
            container.addView(heading);
            View divider = new View(context);
            divider.setBackgroundColor(rule);
            container.addView(divider, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)));
            for (InfoSections.Row row : section.rows) {
                if (row.action) {
                    TextView action = text(context, row.value, ink, typography.bodySp());
                    typography.retry(action);
                    action.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    action.setPadding(dp(context, 12), 0, dp(context, 12), 0);
                    action.setMinHeight(dp(context, 48));
                    container.addView(action);
                    continue;
                }
                LinearLayout line = new LinearLayout(context);
                line.setOrientation(LinearLayout.VERTICAL);
                line.setPadding(0, dp(context, 10), 0, dp(context, 10));
                if (!row.label.isEmpty()) {
                    TextView label = text(context, row.label, muted, typography.labelSp());
                    typography.kicker(label);
                    line.addView(label);
                }
                TextView value = text(context, row.value, ink, typography.bodySp());
                typography.body(value, typography.bodySp());
                if (row.mono) value.setTypeface(typography.jetbrainsMonoMedium);
                line.addView(value);
                container.addView(line);
            }
        }
    }

    private static TextView text(Context context, String value, int color, int sizeSp) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(sizeSp);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return text;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
