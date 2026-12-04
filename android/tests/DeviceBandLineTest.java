package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Map;

public final class DeviceBandLineTest {
    public static void main(String[] args) {
        UiPalette palette = new UiPalette(UiPalette.Theme.LIGHT);
        Context context = new Context() {
            @Override public String getString(int id) {
                return switch (id) {
                    case R.string.device_link_connected -> "USB-C\nConnected";
                    case R.string.device_link_paused -> "USB-C\nPaused";
                    default -> throw new AssertionError(id);
                };
            }
        };
        String mac = "M5 Pro MacBook Pro";
        String fold = "Louis' Z Fold8";
        DeviceBandLine band = new DeviceBandLine(context, fold, mac,
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1, false);
        TextView computer = (TextView) band.getChildAt(0);
        TextView status = (TextView) band.getChildAt(1);
        TextView phone = (TextView) band.getChildAt(2);
        measure(band, 640);
        int inlineHeight = band.getHeight();
        equal(mac, computer.getText());
        equal("USB-C Connected", status.getText());
        equal(fold, phone.getText());
        equal(mac + ", USB-C Connected, " + fold, band.getContentDescription());
        equal(0, computer.getLeft());
        equal(640, status.getLeft() + status.getRight());
        equal(640, phone.getRight());
        equal(computer.getTop() + computer.getBaseline(), status.getTop() + status.getBaseline());
        equal(status.getTop() + status.getBaseline(), phone.getTop() + phone.getBaseline());
        equal(UiPalette.argb(palette.ok()), status.getCurrentTextColor());

        Canvas solid = new Canvas();
        band.dispatchDraw(solid);
        equal(2, solid.lineCount);
        check(solid.lastLineEffect == null);
        equal(1f, solid.lastLineWidth);
        equal((float) (status.getTop() + status.getBaseline()), solid.lastLineY);
        equal((float) (status.getRight() + Space.XS), solid.lastLineX);
        equal((float) (phone.getLeft() - Space.XS), solid.lastLineEndX);

        String longName = mac.repeat(10);
        band.update("Louis' Z Flip6", longName, DeviceLayoutPolicy.LinkState.PAUSED, palette, 1);
        measure(band, 640);
        equal(inlineHeight, band.getHeight());
        check(computer.getWidth() < longName.length() * computer.getTextSize() * 0.6f);
        equal(TextUtils.TruncateAt.END, computer.getEllipsize());
        equal(TextUtils.TruncateAt.END, phone.getEllipsize());
        equal(1, computer.getMaxLines());
        equal(1, phone.getMaxLines());
        equal(640, status.getLeft() + status.getRight());
        equal("USB-C Paused", status.getText());
        Canvas dashed = new Canvas();
        band.dispatchDraw(dashed);
        equal(2, dashed.lineCount);
        check(dashed.lastLineEffect instanceof DashPathEffect);
        equal(UiPalette.argb(palette.ink()), dashed.lastLineColor);

        band.update(fold, mac, DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1.5f);
        measure(band, 640);
        int standardWidth = status.getWidth();
        Object standardFace = status.getTypeface();
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();
            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }
            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        });
        Typography typography = new Typography(context);
        ReaderTextStyle reader = new ReaderTextStyle(typography);
        settings.setReaderMode(true);
        typography.useReader(settings);
        reader.apply(band);
        for (TextView label : new TextView[]{computer, status, phone}) {
            equal(context.getResources().getFont(R.font.opendyslexic_regular), label.getTypeface());
            equal(TypeConfig.READER_BODY_TRACKING, label.getLetterSpacing());
            equal(1, label.getMaxLines());
        }
        measure(band, 640);
        check(status.getWidth() > standardWidth);
        equal(640, status.getLeft() + status.getRight());
        measure(band, 240);
        equal(0, computer.getLeft());
        equal(240, status.getLeft() + status.getRight());
        equal(240, phone.getRight());
        equal(Space.XS, status.getTop() - computer.getBottom());
        equal(Space.XS, phone.getTop() - status.getBottom());
        equal(Space.XS, band.getHeight() - phone.getBottom());
        measure(band, 640);
        equal(computer.getTop(), phone.getTop());

        reader.restore();
        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        typography.useReader(settings);
        reader.apply(band);
        equal(context.getResources().getFont(R.font.atkinson_hyperlegible_regular), status.getTypeface());
        reader.restore();
        settings.setReaderMode(false);
        typography.useReader(settings);
        measure(band, 640);
        check(status.getTypeface() == standardFace);
        equal(0f, status.getLetterSpacing());
        equal(standardWidth, status.getWidth());
        equal(640, status.getLeft() + status.getRight());
        DeviceBandLine inner = new DeviceBandLine(context, fold, mac,
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1, true);
        measure(inner, 450);
        TextView innerComputer = (TextView) inner.getChildAt(0);
        TextView innerPhone = (TextView) inner.getChildAt(2);
        check(innerComputer.getTop() < innerPhone.getTop());
        int stackedHeight = inner.getHeight();
        inner.update(fold, longName, DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1);
        measure(inner, 450);
        equal(stackedHeight, inner.getHeight());
        equal(450, innerComputer.getWidth());
        System.out.println("DeviceBandLineTest: OK");
    }

    private static void measure(DeviceBandLine band, int width) {
        band.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0);
        band.layout(0, 0, band.getMeasuredWidth(), band.getMeasuredHeight());
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
