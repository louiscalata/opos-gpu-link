package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PathEffect;
import android.graphics.DashPathEffect;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Accessible, wrapping text band with a state-specific monochrome rule. */
final class DeviceBandLine extends LinearLayout {
    private final RuleView rule;
    private final TextView line;

    DeviceBandLine(Context context, String phone, String computer,
            DeviceLayoutPolicy.LinkState state, UiPalette palette, float fontScale) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        line = new TextView(context);
        line.setIncludeFontPadding(true);
        line.setSingleLine(false);
        line.setMaxLines(3);
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        rule = new RuleView(context);
        addView(rule, new LayoutParams(LayoutParams.MATCH_PARENT, dp(Space.XS)));
        int vertical = dp(Space.XS);
        setPadding(0, vertical, 0, vertical);
        update(phone, computer, state, palette, fontScale);
    }

    void update(String phone, String computer, DeviceLayoutPolicy.LinkState state,
            UiPalette palette, float fontScale) {
        line.setText(phone + "  ━━  USB-C " + DeviceBandLinePolicy.status(state)
                + "  ━━  " + computer);
        line.setTextColor(Color.parseColor(state == DeviceLayoutPolicy.LinkState.ERROR
                ? palette.error() : palette.ink()));
        line.setTextSize(TypeConfig.body().size(fontScale >= 1.5f));
        setContentDescription(DeviceBandLinePolicy.description(phone, state, computer));
        rule.setState(state, palette);
    }

    void setReaderMode(boolean enabled) {
        int lines = enabled ? Integer.MAX_VALUE : 3;
        if (line.getMaxLines() != lines) line.setMaxLines(lines);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class RuleView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private PathEffect effect;

        RuleView(Context context) {
            super(context);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setState(DeviceLayoutPolicy.LinkState state, UiPalette palette) {
            paint.setColor(state == DeviceLayoutPolicy.LinkState.ERROR
                    ? Color.parseColor(palette.error()) : Color.parseColor(palette.ink()));
            paint.setStrokeWidth(getResources().getDisplayMetrics().density);
            paint.setStyle(Paint.Style.STROKE);
            DeviceBandLinePolicy.Rule kind = DeviceBandLinePolicy.rule(state);
            float density = getResources().getDisplayMetrics().density;
            effect = kind == DeviceBandLinePolicy.Rule.SOLID ? null
                    : kind == DeviceBandLinePolicy.Rule.DASHED
                            ? new DashPathEffect(new float[]{6 * density, 4 * density}, 0)
                            : new DashPathEffect(new float[]{density, 3 * density}, 0);
            paint.setPathEffect(effect);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float y = getHeight() / 2f;
            canvas.drawLine(0, y, getWidth(), y, paint);
        }
    }
}
