package os.opos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.text.TextUtils;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The right-hand screen when the app spans both Surface Duo screens: heat, the USB link and one
 * block per answer lane. It only draws a {@link SpanStatsModel}; it owns no app state.
 */
final class SpanStatsView extends ScrollView {
    private static final class Row {
        final TextView name, state, work;

        Row(TextView name, TextView state, TextView work) {
            this.name = name;
            this.state = state;
            this.work = work;
        }
    }

    private final int basePaddingPx;
    private final LinearLayout column;
    private final List<Row> rows = new ArrayList<>();
    private Typography typography;
    private UiPalette palette;
    private UiPalette styledPalette;
    private TypeChoice styledType;
    private boolean styledReader;
    private float styledFontScale;
    private SpanStatsModel lastModel;
    private TextView kicker, heat, link;

    SpanStatsView(Context context) {
        super(context);
        basePaddingPx = Math.round(20f * context.getResources().getDisplayMetrics().density);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(basePaddingPx, basePaddingPx, basePaddingPx, basePaddingPx);
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        setFillViewport(true);
        setAccessibilityPaneTitle(context.getString(R.string.span_live_stats));
        setOnApplyWindowInsetsListener((view, insets) -> {
            int top = 0;
            int bottom = 0;
            int right = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = bars.top;
                bottom = bars.bottom;
                right = bars.right;
            }
            column.setPadding(basePaddingPx, basePaddingPx + top, basePaddingPx + right,
                    basePaddingPx + bottom);
            return insets;
        });
    }

    /** Safe to call again on a theme or type change; the next render redraws everything. */
    void style(Typography typography, UiPalette palette) {
        this.typography = typography;
        this.palette = palette;
        float fontScale = getResources().getConfiguration().fontScale;
        if (styledPalette != null && palette.light() == styledPalette.light() && typography.choice().equals(styledType)
                && typography.readerEnabled() == styledReader && fontScale == styledFontScale) return;
        styledPalette = palette;
        styledType = typography.choice();
        styledReader = typography.readerEnabled();
        styledFontScale = fontScale;
        setBackgroundColor(Color.parseColor(palette.paper()));
        rebuild();
        if (lastModel != null) bind(lastModel);
    }

    void render(SpanStatsModel model) {
        if (model == null || typography == null || palette == null) return;
        if (model.equals(lastModel)) return;
        lastModel = model;
        bind(model);
    }

    private void rebuild() {
        column.removeAllViews();
        rows.clear();
        kicker = text(false);
        kicker.setText(R.string.span_live_stats);
        kicker.setAccessibilityHeading(true);
        kicker.setTextColor(Color.parseColor(palette.label()));
        column.addView(kicker);
        heat = text(false);
        heat.setTypeface(typography.interSemibold);
        heat.setPadding(0, dp(12), 0, 0);
        column.addView(heat);
        link = text(false);
        link.setTypeface(typography.interSemibold);
        link.setPadding(0, dp(4), 0, dp(8));
        column.addView(link);
    }

    private void bind(SpanStatsModel model) {
        int status = model.heatStatus();
        String heatText = HeatMeter.known(status)
                ? getContext().getString(HeatMeter.label(false), getContext().getString(HeatMeter.word(status)))
                : "";
        heat.setText(heatText);
        heat.setVisibility(TextUtils.isEmpty(heatText) ? GONE : VISIBLE);
        heat.setTextColor(Color.parseColor(HeatMeter.textColor(status, palette)));
        String chip = HeatMeter.chipColor(status, palette);
        heat.setBackgroundColor(chip == null ? Color.TRANSPARENT : Color.parseColor(chip));
        String linkText = getContext().getString(DeviceLayoutPolicy.linkLabel(model.linkState()));
        link.setText(linkText.replace('\n', ' ').trim());
        link.setTextColor(Color.parseColor(DeviceLayoutPolicy.linkColor(model.linkState(), palette)));
        while (rows.size() > model.lanes().size()) {
            Row gone = rows.remove(rows.size() - 1);
            column.removeView(gone.name);
            column.removeView(gone.state);
            column.removeView(gone.work);
        }
        while (rows.size() < model.lanes().size()) addRow();
        for (int i = 0; i < rows.size(); i++) bindRow(rows.get(i), model.lanes().get(i));
    }

    private void addRow() {
        TextView name = text(false);
        name.setTextColor(Color.parseColor(palette.label()));
        name.setPadding(0, dp(12), 0, 0);
        TextView state = text(false);
        TextView work = text(true);
        work.setVisibility(GONE);
        column.addView(name);
        column.addView(state);
        column.addView(work);
        rows.add(new Row(name, state, work));
    }

    private void bindRow(Row row, SpanStatsModel.Lane lane) {
        row.name.setText(lane.name());
        row.state.setText(lane.state());
        row.state.setContentDescription(lane.working()
                ? WorkingIndicator.spoken(lane.state(), lane.words()) : null);
        row.state.setTextColor(Color.parseColor(palette.colorForTone(UiPalette.tone(lane.state()))));
        row.work.setVisibility(lane.working() ? VISIBLE : GONE);
        if (lane.working()) {
            row.work.setTextColor(Color.parseColor(palette.ink()));
            row.work.setText(lane.workingLine());
        }
    }

    private TextView text(boolean working) {
        TextView view = new TextView(getContext());
        typography.state(view);
        if (working) {
            view.setIncludeFontPadding(false);
            view.setSingleLine(true);
            view.setEllipsize(TextUtils.TruncateAt.END);
            view.setPadding(0, dp(Space.XS), 0, dp(Space.XS));
            // The state line above already says "Streaming…" or "Thinking…" to TalkBack.
            view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

}
