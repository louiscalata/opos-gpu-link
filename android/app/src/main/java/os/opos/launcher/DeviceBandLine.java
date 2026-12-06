package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PathEffect;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class DeviceBandLine extends LinearLayout {
    private final TextView computer, status, phone, statusProbe;
    private final Paint rule = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stackedRule = new Paint(0);
    private final int gap;
    private final boolean preferFullNames;
    private DeviceBandLinePolicy.Fit fit;
    private int baseline, rowHeight;

    DeviceBandLine(Context context, String phone, String computer,
            DeviceLayoutPolicy.LinkState state, UiPalette palette, float fontScale,
            boolean preferFullNames) {
        super(context);
        this.preferFullNames = preferFullNames;
        float density = getResources().getDisplayMetrics().density;
        gap = Math.round(Space.XS * density);
        rule.setStrokeWidth(density);
        rule.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        this.computer = addLabel();
        status = addLabel();
        this.phone = addLabel();
        update(phone, computer, state, palette, fontScale);
        statusProbe = newLabel();
        statusProbe.setLayoutParams(new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    private TextView addLabel() {
        TextView label = newLabel();
        label.setTag(R.id.keeps_color, Boolean.TRUE);
        addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return label;
    }

    private TextView newLabel() {
        TextView label = new TextView(getContext());
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return label;
    }

    void update(String phone, String computer, DeviceLayoutPolicy.LinkState state,
            UiPalette palette, float fontScale) {
        int ink = DeviceBandLinePolicy.ruleColor(state, palette);
        String link = statusText(state);
        int size = TypeConfig.body().size(fontScale >= 1.5f);
        updateLabel(this.computer, computer, size, ink);
        updateLabel(status, link, size, DeviceBandLinePolicy.statusColor(state, palette));
        updateLabel(this.phone, phone, size, ink);
        String description = DeviceBandLinePolicy.description(computer, link, phone);
        if (!description.contentEquals(getContentDescription() == null
                ? "" : getContentDescription())) {
            setContentDescription(description);
        }
        rule.setColor(ink);
        stackedRule.setColor(ink);
        stackedRule.setStyle(Paint.Style.FILL);
        float density = rule.getStrokeWidth();
        PathEffect effect = switch (DeviceBandLinePolicy.rule(state)) {
            case SOLID -> null;
            case DASHED -> new DashPathEffect(new float[]{6 * density, 4 * density}, 0);
            case DOTTED -> new DashPathEffect(new float[]{density, 3 * density}, 0);
        };
        rule.setPathEffect(effect);
        invalidate();
    }

    private String statusText(DeviceLayoutPolicy.LinkState state) {
        return getContext().getString(DeviceBandLinePolicy.statusLabel(state)).replace('\n', ' ');
    }

    private static void updateLabel(TextView label, String text, int size, int color) {
        if (!text.contentEquals(label.getText())) label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
    }

    private int widestStatusWidth(int statusWidth) {
        statusProbe.setTextSize(TypedValue.COMPLEX_UNIT_PX, status.getTextSize());
        statusProbe.setTypeface(status.getTypeface());
        statusProbe.setLetterSpacing(status.getLetterSpacing());
        statusProbe.setFontFeatureSettings(status.getFontFeatureSettings());
        statusProbe.setIncludeFontPadding(status.getIncludeFontPadding());
        statusProbe.setPadding(status.getPaddingLeft(), status.getPaddingTop(),
                status.getPaddingRight(), status.getPaddingBottom());
        statusProbe.setMinimumWidth(status.getMinimumWidth());
        int minWidth = status.getMinWidth();
        if (minWidth >= 0) {
            statusProbe.setMinWidth(minWidth);
        } else {
            statusProbe.setMinEms(status.getMinEms());
        }
        if (Build.VERSION.SDK_INT >= 35) {
            statusProbe.setUseBoundsForWidth(status.getUseBoundsForWidth());
        }
        int widestStatus = statusWidth;
        CharSequence currentLabel = status.getText();
        for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
            if (state == DeviceLayoutPolicy.LinkState.CABLE_OUT) continue;
            String label = statusText(state);
            if (!label.contentEquals(currentLabel)) {
                statusProbe.setText(label);
                statusProbe.measure(0, 0);
                widestStatus = Math.max(widestStatus, statusProbe.getMeasuredWidth());
            }
        }
        return widestStatus;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        computer.measure(0, 0);
        status.measure(0, 0);
        phone.measure(0, 0);
        int statusWidth = status.getMeasuredWidth();
        int widestStatus = widestStatusWidth(statusWidth);
        int desired = widestStatus + 2 * (3 * gap
                + Math.max(computer.getMeasuredWidth(), phone.getMeasuredWidth()));
        int width = resolveSize(desired, widthSpec);
        fit = DeviceBandLinePolicy.fit(width, computer.getMeasuredWidth(),
                statusWidth, phone.getMeasuredWidth(), gap,
                Math.round(8 * computer.getTextSize()), preferFullNames, widestStatus);
        measureLabel(computer, fit.computerWidth());
        measureLabel(status, fit.statusWidth());
        measureLabel(phone, fit.phoneWidth());
        baseline = Math.max(computer.getBaseline(), Math.max(status.getBaseline(), phone.getBaseline()));
        int descent = Math.max(belowBaseline(computer),
                Math.max(belowBaseline(status), belowBaseline(phone)));
        rowHeight = baseline + descent;
        int height = 2 * gap + rowHeight;
        if (fit.stacked()) height += 2 * (rowHeight + gap);
        setMeasuredDimension(width, resolveSize(height, heightSpec));
    }

    private static int belowBaseline(TextView label) {
        return label.getMeasuredHeight() - label.getBaseline();
    }

    private static void measureLabel(TextView label, int width) {
        label.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), 0);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int step = fit.stacked() ? rowHeight + gap : 0;
        place(computer, 0, gap);
        place(status, fit.statusLeft(), gap + step);
        place(phone, getWidth() - fit.phoneWidth(), gap + 2 * step);
    }

    private void place(TextView label, int x, int rowTop) {
        int y = rowTop + baseline - label.getBaseline();
        label.layout(x, y, x + label.getMeasuredWidth(), y + label.getMeasuredHeight());
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (fit.stacked()) {
            float y = gap + rowHeight + gap / 2f;
            if (DesignTokens.active != null) {
                int thickness = Math.max(1, Math.round(rule.getStrokeWidth()));
                int top = Math.round(y - thickness / 2f);
                canvas.drawRect(0, top, getWidth(), top + thickness, stackedRule);
                top += rowHeight + gap;
                canvas.drawRect(0, top, getWidth(), top + thickness, stackedRule);
            } else {
                canvas.drawLine(0, y, getWidth(), y, rule);
                y += rowHeight + gap;
                canvas.drawLine(0, y, getWidth(), y, rule);
            }
        } else {
            int y = gap + baseline;
            canvas.drawLine(computer.getRight() + gap, y, status.getLeft() - gap, y, rule);
            canvas.drawLine(status.getRight() + gap, y, phone.getLeft() - gap, y, rule);
        }
    }
}
