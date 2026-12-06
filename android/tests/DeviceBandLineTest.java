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
    public static void main(String[] args) throws Exception {
        UiPalette palette = new UiPalette(UiPalette.Theme.LIGHT);
        Context context = new BandContext(1, 1);
        String mac = "M5 Pro MacBook Pro";
        String fold = "Galaxy Z Fold8";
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
        band.update("Galaxy Z Flip 6", longName, DeviceLayoutPolicy.LinkState.PAUSED, palette, 1);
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
        Canvas defaultRules = new Canvas();
        inner.dispatchDraw(defaultRules);
        equal(2, defaultRules.lineCount);
        equal(0, defaultRules.rectCount);
        DesignTokens.active = DesignTokens.OPTION_C;
        Canvas ledgerRules = new Canvas();
        inner.dispatchDraw(ledgerRules);
        equal(0, ledgerRules.lineCount);
        equal(2, ledgerRules.rectCount);
        equal((float) Math.round(ledgerRules.lastRectTop), ledgerRules.lastRectTop);
        equal(1f, ledgerRules.lastRectBottom - ledgerRules.lastRectTop);
        DeviceBandLine flipInner = new DeviceBandLine(new BandContext(2.625f, 1),
                "Galaxy Z Flip 6", mac, DeviceLayoutPolicy.LinkState.CONNECTED,
                palette, 1, true);
        measure(flipInner, 1016);
        Canvas flipRules = new Canvas();
        flipInner.dispatchDraw(flipRules);
        equal(2, flipRules.rectCount);
        equal(3f, flipRules.lastRectBottom - flipRules.lastRectTop);
        equal((float) Math.round(flipRules.lastRectTop), flipRules.lastRectTop);
        DesignTokens.active = null;
        TextView innerComputer = (TextView) inner.getChildAt(0);
        TextView innerPhone = (TextView) inner.getChildAt(2);
        check(innerComputer.getTop() < innerPhone.getTop());
        int stackedHeight = inner.getHeight();
        inner.update(fold, longName, DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1);
        measure(inner, 450);
        equal(stackedHeight, inner.getHeight());
        equal(450, innerComputer.getWidth());
        for (float scale : new float[]{0.8f, 1f, 1.3f, 1.5f}) {
            checkStableBand(palette, "Fold inner", 810, 2.25f, scale, fold, "MacBook Pro M5", true);
            checkStableBand(palette, "Flip main", 1016, 2.625f, scale, "Galaxy Z Flip 6", mac, false);
            checkStableBand(palette, "Flip cover", 700, 2f, scale, "Galaxy Z Flip 6", mac, false);
            checkStableBand(palette, "Fold cover", 1194, 2.25f, scale, fold, mac, false);
        }
        checkStatusTextWrites(palette);
        checkConfigurationChanges(palette, fold, "MacBook Pro M5");
        checkBoundary(palette, 0);
        checkBoundary(palette, 7);
        checkStatusWidthBoundary(palette, 300, 0, false);
        checkStatusWidthBoundary(palette, 125, 7, true);
        System.out.println("DeviceBandLineTest: OK");
    }

    private static void checkStatusTextWrites(UiPalette palette) throws Exception {
        DeviceBandLine band = new DeviceBandLine(new BandContext(1, 1), "Phone", "Computer",
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1, false);
        TextView status = (TextView) band.getChildAt(1);
        equal(1, status.getTextSetCount());
        measure(band, 640);
        measure(band, 500);
        equal(1, status.getTextSetCount());
        equal("USB-C Connected", status.getText());
        band.update("Phone", "Computer", DeviceLayoutPolicy.LinkState.WAITING, palette, 1);
        equal(2, status.getTextSetCount());
        measure(band, 500);
        measure(band, 640);
        equal(2, status.getTextSetCount());
        equal("USB-C Waiting", status.getText());
    }

    private static final class BandContext extends Context {
        private final android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        private final android.content.res.Resources resources = new android.content.res.Resources() {
            @Override public android.util.DisplayMetrics getDisplayMetrics() { return metrics; }
        };
        private final Map<Integer, String> labels = new HashMap<>();

        BandContext(float density, float scale) throws Exception {
            metrics.density = density;
            setScale(scale);
            labels.put(R.string.device_link_connected, TestStrings.string("device_link_connected"));
            labels.put(R.string.device_link_waiting, TestStrings.string("device_link_waiting"));
            labels.put(R.string.device_link_paused, TestStrings.string("device_link_paused"));
            labels.put(R.string.device_link_error, TestStrings.string("device_link_error"));
        }

        void setScale(float scale) {
            metrics.scaledDensity = metrics.density * scale;
        }

        @Override public android.content.res.Resources getResources() { return resources; }
        @Override public String getString(int id) { return labels.get(id).replace("\\n", "\n"); }
    }

    private static void checkConfigurationChanges(UiPalette palette, String phone, String computer)
            throws Exception {
        BandContext context = new BandContext(2.25f, 0.8f);
        DeviceLayoutPolicy.LinkState waiting = DeviceLayoutPolicy.LinkState.WAITING;
        DeviceBandLine band = new DeviceBandLine(context, phone, computer, waiting, palette, 0.8f, true);
        measure(band, 810);
        equal(3, rows(band));
        measure(band, 1194);
        equal(1, rows(band));

        context.setScale(1.3f);
        band.update(phone, computer, waiting, palette, 1.3f);
        measure(band, 1194);
        equal(3, rows(band));
        context.setScale(0.8f);
        band.update(phone, computer, waiting, palette, 0.8f);
        measure(band, 1194);
        equal(1, rows(band));

        int error = R.string.device_link_error;
        String original = context.labels.put(error, "USB-C Verbindung zum Computer fehlgeschlagen");
        measure(band, 1194);
        equal(3, rows(band));
        context.labels.put(error, original);
        measure(band, 1194);
        equal(1, rows(band));

        measure(band, 810);
        equal(3, rows(band));
    }

    private static void checkBoundary(UiPalette palette, int statusPadding) throws Exception {
        Context context = new BandContext(2.25f, 0.8f);
        String name = "Galaxy Z Fold";
        DeviceBandLine band = new DeviceBandLine(context, name, name,
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, 0.8f, true);
        TextView computer = (TextView) band.getChildAt(0);
        TextView status = (TextView) band.getChildAt(1);
        TextView phone = (TextView) band.getChildAt(2);
        computer.setPadding(0, 0, 18, 0);
        phone.setPadding(18, 0, 0, 0);
        status.setPadding(statusPadding, 0, 0, 0);
        computer.measure(0, 0);
        status.measure(0, 0);
        equal(257, computer.getMeasuredWidth());
        equal(276 + statusPadding, status.getMeasuredWidth());

        // The base stacks at 843 px and fits inline one pixel later.
        for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
            band.update(name, name, state, palette, 0.8f);
            measure(band, 843 + statusPadding);
            equal(3, rows(band));
            measure(band, 844 + statusPadding);
            equal(1, rows(band));
        }
    }

    private static void checkStatusWidthBoundary(UiPalette palette, int minWidth,
            int horizontalPadding, boolean useBoundsForWidth) throws Exception {
        String name = "MMMMMMMMMMMMMMMM";
        DeviceBandLine band = new DeviceBandLine(new BandContext(1, 1), name, name,
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, 1, false);
        TextView computer = (TextView) band.getChildAt(0);
        TextView status = (TextView) band.getChildAt(1);
        TextView phone = (TextView) band.getChildAt(2);
        status.setMinWidth(minWidth);
        status.setPadding(horizontalPadding / 2, 0, horizontalPadding - horizontalPadding / 2, 0);
        status.setUseBoundsForWidth(useBoundsForWidth);
        status.measure(0, 0);
        int baselineWidth = status.getMeasuredWidth();
        equal(Math.max(minWidth, 153 + horizontalPadding), baselineWidth);
        // The base fits ordinary names at eight readable ems plus three gaps per side.
        int inlineWidth = baselineWidth + 2 * (8 * 14 + 3 * Space.XS);
        for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
            band.update(name, name, state, palette, 1);
            computer.setTextSize(14);
            phone.setTextSize(14);
            measure(band, inlineWidth - 1);
            equal(3, rows(band));
            measure(band, inlineWidth);
            if (rows(band) != 1) {
                throw new AssertionError(state + " stacked at " + inlineWidth + " px");
            }
        }
    }

    private static int rows(DeviceBandLine band) {
        TextView computer = (TextView) band.getChildAt(0);
        TextView status = (TextView) band.getChildAt(1);
        return status.getTop() > computer.getTop() ? 3 : 1;
    }

    private static void checkStableBand(UiPalette palette, String screen, int width,
            float density, float scale, String phoneName, String computerName, boolean fullNames)
            throws Exception {
        Context context = new BandContext(density, scale);
        DeviceBandLine band = new DeviceBandLine(context, phoneName, computerName,
                DeviceLayoutPolicy.LinkState.CONNECTED, palette, scale, fullNames);
        TextView computer = (TextView) band.getChildAt(0);
        TextView status = (TextView) band.getChildAt(1);
        measure(band, width);
        int height = band.getHeight();
        int rows = rows(band);
        TextView phone = (TextView) band.getChildAt(2);
        int computerWidth = computer.getWidth();
        int statusWidth = status.getWidth();
        int phoneWidth = phone.getWidth();
        computer.measure(0, 0);
        status.measure(0, 0);
        phone.measure(0, 0);
        // The base fits the band using only the visible Connected label.
        int sideSpace = (width - Math.min(width, status.getMeasuredWidth())) / 2;
        int nameSpace = sideSpace - 3 * Math.round(Space.XS * density);
        int longest = Math.max(computer.getMeasuredWidth(), phone.getMeasuredWidth());
        int needed = fullNames ? longest : Math.min(longest, Math.round(8 * computer.getTextSize()));
        boolean baselineStacked = nameSpace < needed;
        int nameLimit = baselineStacked ? width : nameSpace;
        equal(baselineStacked ? 3 : 1, rows);
        equal(Math.min(computer.getMeasuredWidth(), nameLimit), computerWidth);
        equal(width - 2 * sideSpace, statusWidth);
        equal(Math.min(phone.getMeasuredWidth(), nameLimit), phoneWidth);
        for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
            band.update(phoneName, computerName, state, palette, scale);
            measure(band, width);
            if (height != band.getHeight() || rows != rows(band)) {
                throw new AssertionError(screen + " at " + scale + ": " + state + " changed band height "
                        + height + " to " + band.getHeight());
            }
            String label = context.getString(DeviceBandLinePolicy.statusLabel(state)).replace('\n', ' ');
            equal(computerName + ", " + label + ", " + phoneName, band.getContentDescription());
        }
        System.out.printf("%s %.1f: %d rows, %d px%n", screen, scale, rows, height);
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
