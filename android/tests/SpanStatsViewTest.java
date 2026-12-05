package os.opos.launcher;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

public final class SpanStatsViewTest {
    public static void main(String[] args) throws Exception {
        DisplayMetrics metrics = new DisplayMetrics();
        metrics.density = 1f;
        metrics.scaledDensity = 1.5f;
        Resources resources = new Resources() {
            @Override public DisplayMetrics getDisplayMetrics() { return metrics; }
            @Override public android.content.res.Configuration getConfiguration() {
                android.content.res.Configuration config = new android.content.res.Configuration();
                config.fontScale = 1.5f;
                return config;
            }
        };
        Context context = new Context() {
            @Override public Resources getResources() { return resources; }
            @Override public String getString(int id) {
                if (id == R.string.span_live_stats) return "Live stats";
                if (id == R.string.span_heat) return "Heat";
                if (id == R.string.span_link) return "USB-C link";
                if (id == R.string.span_lane_status) return "Lane status";
                if (id == R.string.span_not_measured) return "Not measured";
                if (id == R.string.device_link_connected) return "USB-C\nConnected";
                if (id == R.string.heat_warm) return "warm";
                if (id == R.string.heat_hot) return "hot";
                return super.getString(id);
            }
            @Override public String getString(int id, Object... args) {
                if (id == R.string.heat_label) return String.format("Phone %s", args);
                if (id == R.string.heat_description) return String.format("Phone is %s", args);
                if (id == R.string.answer_comparison_byline) return String.format("%s · %s · %s", args);
                return super.getString(id, args);
            }
        };
        UiPalette palette = new UiPalette(UiPalette.Theme.DARK);
        SpanStatsModel missing = new SpanStatsModel(-1, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("Phone", "", 0)));

        DesignTokens.active = null;
        SpanStatsView original = new SpanStatsView(context);
        original.style(new Typography(context), palette);
        original.render(missing);
        LinearLayout oldColumn = (LinearLayout) original.getChildAt(0);
        check(oldColumn.getPaddingLeft() == 20 && oldColumn.getChildCount() == 4);
        check(oldColumn.getChildAt(1).getVisibility() == View.GONE);
        check(((TextView) oldColumn.getChildAt(2)).getText().toString().equals("USB-C Connected"));
        LinearLayout oldLane = (LinearLayout) oldColumn.getChildAt(3);
        check(oldLane.getBackground() == null && oldLane.getChildAt(3).getVisibility() == View.GONE);

        DesignTokens.active = DesignTokens.OPTION_C;
        SpanStatsView ledger = new SpanStatsView(context);
        ledger.style(new Typography(context), palette);
        ledger.render(missing);
        LinearLayout column = (LinearLayout) ledger.getChildAt(0);
        check(column.getPaddingLeft() == 16 && column.getChildCount() == 4);
        check(((TextView) column.getChildAt(0)).getText().toString().equals("Live stats"));
        LinearLayout heat = card(column, 1, "Heat", palette);
        LinearLayout link = card(column, 2, "USB-C link", palette);
        LinearLayout lane = card(column, 3, "Phone", palette);
        check(((TextView) heat.getChildAt(1)).getText().toString().equals("Not measured"));
        check(heat.getChildAt(1).getPaddingLeft() == 8
                && heat.getChildAt(1).getPaddingTop() == 8
                && heat.getChildAt(1).getPaddingRight() == 8
                && heat.getChildAt(1).getPaddingBottom() == 8);
        check(((TextView) link.getChildAt(1)).getText().toString().equals("USB-C Connected"));
        check(((TextView) lane.getChildAt(1)).getText().toString().isEmpty());
        check(lane.getChildAt(2).getVisibility() == View.GONE);
        check(lane.getChildAt(0).isAccessibilityHeading()
                && !lane.getChildAt(1).isAccessibilityHeading());

        ledger.render(new SpanStatsModel(-1, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("", "", 0))));
        check(((TextView) lane.getChildAt(0)).getText().toString().equals("Lane status"));
        check(((TextView) lane.getChildAt(1)).getText().toString().isEmpty());
        check(lane.getChildAt(2).getVisibility() == View.GONE);

        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography,
                typography.metrics, 0, 0, 0, row -> null);
        for (String state : new String[]{"Failed", "Failed — model stopped",
                "This model could not start.", "Garbled — Retry", "Stopped", "Done",
                "Paused", "Queued", "Working"}) {
            for (int words : new int[]{0, 7}) {
                ledger.render(new SpanStatsModel(-1, DeviceLayoutPolicy.LinkState.CONNECTED,
                        List.of(new SpanStatsModel.Lane("Phone", state, words))));
                scoreboard.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                        new NewspaperSummary.Lane("Phone", "answer", state, null, null,
                                true, words, false, null, false, "phone"))), true));
                scoreboard.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                java.lang.reflect.Field details = ScoreboardView.class.getDeclaredField("details");
                details.setAccessible(true);
                String detail = ((android.text.StaticLayout[]) details.get(scoreboard))[0]
                        .getText().toString();
                boolean scoreboardWords = detail.contains(words + " words");
                boolean paneWords = lane.getChildAt(2).getVisibility() == View.VISIBLE;
                check(paneWords == scoreboardWords);
                if (paneWords) check(((TextView) lane.getChildAt(2)).getText().toString()
                        .equals(words + " words"));
            }
        }
        check(((TextView) lane.getChildAt(0)).getText().toString().equals("Phone"));

        ledger.render(new SpanStatsModel(2, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("Phone", "Done", 7))));
        check(((TextView) heat.getChildAt(1)).getText().toString().equals("Phone warm"));
        check(((TextView) lane.getChildAt(1)).getText().toString().equals("Done"));
        check(((TextView) lane.getChildAt(1)).getCurrentTextColor()
                == Color.parseColor(palette.ok()));
        check(((TextView) lane.getChildAt(2)).getText().toString().equals("7 words"));
        ledger.render(new SpanStatsModel(2, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("Phone", "Stopped", 7))));
        check(lane.getChildAt(2).getVisibility() == View.VISIBLE);
        check(((TextView) lane.getChildAt(2)).getText().toString().equals("7 words"));
        ledger.render(new SpanStatsModel(2, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("Phone", "Failed — model stopped", 7))));
        check(lane.getChildAt(2).getVisibility() == View.VISIBLE);
        check(((TextView) lane.getChildAt(2)).getText().toString().equals("7 words"));
        ledger.render(new SpanStatsModel(3, DeviceLayoutPolicy.LinkState.CONNECTED,
                List.of(new SpanStatsModel.Lane("Phone", "Done", 7))));
        TextView heatValue = (TextView) heat.getChildAt(1);
        heat.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        heat.layout(0, 0, 360, heat.getMeasuredHeight());
        check(heatValue.getWidth() < heat.getWidth() - heat.getPaddingLeft()
                - heat.getPaddingRight());
        check(heatValue.getMeasuredWidth() >= Math.ceil(heatValue.getPaint().measureText(
                heatValue.getText().toString())) + 16);
        check(heatValue.getCurrentTextColor() == Color.parseColor(palette.paper()));
        check(((ColorDrawable) heatValue.getBackground()).getColor()
                == Color.parseColor(palette.ink()));
        DesignTokens.active = null;
        System.out.println("SpanStatsViewTest: OK");
    }

    private static LinearLayout card(LinearLayout column, int index, String title,
                                     UiPalette palette) {
        LinearLayout card = (LinearLayout) column.getChildAt(index);
        check(card.getBackground() instanceof GradientDrawable);
        GradientDrawable background = (GradientDrawable) card.getBackground();
        check(background.getCornerRadius() == 16f);
        check(background.getFillColor() == Color.parseColor(palette.surface()));
        check(card.getPaddingLeft() == 16 && card.getPaddingRight() == 16);
        check(((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin == 8);
        check(((TextView) card.getChildAt(0)).getText().toString().equals(title));
        check(((TextView) card.getChildAt(0)).getTextSize() > 12f);
        return card;
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
