package os.opos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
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
    private record Row(LinearLayout section, TextView name, TextView state, TextView words) {}

    private final int basePaddingPx;
    private final LinearLayout column;
    private final List<Row> rows = new ArrayList<>();
    private Typography typography;
    private UiPalette palette;
    private UiPalette styledPalette;
    private TypeChoice styledType;
    private boolean styledReader;
    private boolean styledLedger;
    private float styledFontScale;
    private SpanStatsModel lastModel;
    private TextView heat, link;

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
            int padding = DesignTokens.active == null ? basePaddingPx : dp(Space.L);
            column.setPadding(padding, padding + top, padding + right, padding + bottom);
            return insets;
        });
    }

    /** Safe to call again on a theme or type change; the next render redraws everything. */
    void style(Typography typography, UiPalette palette) {
        this.typography = typography;
        this.palette = palette;
        float fontScale = getResources().getConfiguration().fontScale;
        boolean ledger = DesignTokens.active != null;
        if (styledPalette != null && palette.light() == styledPalette.light() && typography.choice().equals(styledType)
                && typography.readerEnabled() == styledReader && fontScale == styledFontScale
                && ledger == styledLedger) return;
        styledPalette = palette;
        styledType = typography.choice();
        styledReader = typography.readerEnabled();
        styledLedger = ledger;
        styledFontScale = fontScale;
        setBackgroundColor(Color.parseColor(palette.paper()));
        if (ledger) {
            column.setPadding(dp(Space.L), dp(Space.L), dp(Space.L), dp(Space.L));
            requestApplyInsets();
        }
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
        TextView title = new TextView(getContext());
        typography.headline(title, typography.headingSp());
        title.setText(R.string.span_live_stats);
        title.setAccessibilityHeading(true);
        title.setTextColor(Color.parseColor(palette.ink()));
        column.addView(title);

        if (DesignTokens.active != null) {
            LinearLayout heatCard = ledgerCard(R.string.span_heat);
            heat = text();
            heat.setPadding(dp(Space.S), dp(Space.S), dp(Space.S), dp(Space.S));
            heatCard.addView(heat, new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            LinearLayout linkCard = ledgerCard(R.string.span_link);
            link = text();
            linkCard.addView(link);
            return;
        }

        heat = text();
        heat.setTypeface(typography.interSemibold);
        heat.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams heatParams = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        heatParams.topMargin = dp(12);
        column.addView(heat, heatParams);

        link = text();
        link.setTypeface(typography.interSemibold);
        link.setPadding(0, dp(8), 0, dp(12));
        column.addView(link);
    }

    private void bind(SpanStatsModel model) {
        int status = model.heatStatus();
        boolean known = HeatMeter.known(status);
        if (DesignTokens.active != null) {
            String missing = getContext().getString(R.string.span_not_measured);
            heat.setText(known ? getContext().getString(HeatMeter.label(false),
                    getContext().getString(HeatMeter.word(status))) : missing);
            heat.setContentDescription(known ? getContext().getString(R.string.heat_description,
                    getContext().getString(HeatMeter.word(status))) : missing);
            heat.setTextColor(Color.parseColor(HeatMeter.textColor(status, palette)));
            String chip = HeatMeter.chipColor(status, palette);
            heat.setBackgroundColor(chip == null ? Color.TRANSPARENT : Color.parseColor(chip));
            link.setText(DeviceLayoutPolicy.oneLine(
                    getContext().getString(DeviceLayoutPolicy.linkLabel(model.linkState()))));
            link.setTextColor(Color.parseColor(
                    DeviceLayoutPolicy.linkColor(model.linkState(), palette)));
            while (rows.size() > model.lanes().size()) {
                column.removeView(rows.remove(rows.size() - 1).section());
            }
            while (rows.size() < model.lanes().size()) addRow();
            for (int i = 0; i < rows.size(); i++) bindRow(rows.get(i), model.lanes().get(i));
            return;
        }
        heat.setVisibility(known ? VISIBLE : GONE);
        if (known) {
            String temperature = getContext().getString(HeatMeter.word(status));
            heat.setText(getContext().getString(HeatMeter.label(false), temperature));
            heat.setContentDescription(getContext().getString(R.string.heat_description, temperature));
            heat.setTextColor(Color.parseColor(HeatMeter.textColor(status, palette)));
            String chip = HeatMeter.chipColor(status, palette);
            heat.setBackgroundColor(chip == null ? Color.TRANSPARENT : Color.parseColor(chip));
        }
        String linkText = getContext().getString(DeviceLayoutPolicy.linkLabel(model.linkState()));
        link.setText(DeviceLayoutPolicy.oneLine(linkText));
        link.setTextColor(Color.parseColor(DeviceLayoutPolicy.linkColor(model.linkState(), palette)));
        while (rows.size() > model.lanes().size()) {
            column.removeView(rows.remove(rows.size() - 1).section());
        }
        while (rows.size() < model.lanes().size()) addRow();
        for (int i = 0; i < rows.size(); i++) bindRow(rows.get(i), model.lanes().get(i));
    }

    private void addRow() {
        if (DesignTokens.active != null) {
            LinearLayout section = ledgerCard(R.string.span_lane_status);
            TextView name = (TextView) section.getChildAt(0);
            TextView state = text();
            TextView words = text();
            section.addView(state);
            section.addView(words);
            rows.add(new Row(section, name, state, words));
            return;
        }
        LinearLayout section = new LinearLayout(getContext());
        section.setOrientation(LinearLayout.VERTICAL);
        View rule = new View(getContext());
        rule.setBackgroundColor(Color.parseColor(palette.stroke()));
        int stroke = getResources().getDimensionPixelSize(R.dimen.card_stroke);
        section.addView(rule, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, stroke));

        TextView name = text();
        name.setTypeface(typography.interSemibold);
        name.setAccessibilityHeading(true);
        name.setPadding(0, dp(12), 0, dp(4));
        TextView state = text();
        TextView words = text();
        section.addView(name);
        section.addView(state);
        section.addView(words);
        section.setPadding(0, 0, 0, dp(12));
        column.addView(section);
        rows.add(new Row(section, name, state, words));
    }

    private void bindRow(Row row, SpanStatsModel.Lane lane) {
        if (DesignTokens.active != null) {
            row.name().setText(lane.name().isEmpty()
                    ? getContext().getString(R.string.span_lane_status) : lane.name());
            row.state().setText(lane.state());
            row.state().setTextColor(Color.parseColor(palette.colorForTone(
                    UiPalette.tone(lane.state()))));
            String status = SpanStatsModel.laneStatus(lane.state());
            boolean showWords = "Done".equals(status)
                    || ("Stopped".equals(status) || status.startsWith("Failed"))
                    && lane.words() > 0;
            row.words().setVisibility(showWords ? VISIBLE : GONE);
            if (showWords) row.words().setText(getResources().getQuantityString(
                    R.plurals.answer_comparison_words, lane.words(), lane.words()));
            row.words().setTextColor(Color.parseColor(palette.label()));
            return;
        }
        row.name().setText(lane.name());
        row.state().setText(lane.state());
        row.state().setTextColor(Color.parseColor(palette.colorForTone(UiPalette.tone(lane.state()))));
        row.words().setVisibility(lane.words() > 0 ? VISIBLE : GONE);
        if (lane.words() > 0) {
            row.words().setText(getResources().getQuantityString(
                    R.plurals.answer_comparison_words, lane.words(), lane.words()));
        }
    }

    private TextView text() {
        TextView view = new TextView(getContext());
        typography.state(view);
        view.setTextColor(Color.parseColor(palette.ink()));
        return view;
    }

    private LinearLayout ledgerCard(int labelId) {
        LinearLayout section = new LinearLayout(getContext());
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(Space.L), dp(Space.L), dp(Space.L), dp(Space.L));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.parseColor(palette.surface()));
        background.setStroke(getResources().getDimensionPixelSize(R.dimen.card_stroke),
                Color.parseColor(palette.stroke()));
        background.setCornerRadius(dp(Space.L));
        section.setBackground(background);
        TextView label = text();
        label.setText(labelId);
        label.setTextColor(Color.parseColor(palette.label()));
        label.setAccessibilityHeading(true);
        label.setPadding(0, 0, 0, dp(Space.S));
        section.addView(label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(Space.S);
        column.addView(section, params);
        return section;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
