package os.opos.launcher;

import android.app.Activity;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.view.Display;

/** Reads window-local extension bounds before consulting the device fallback. */
final class HingeProbe {
    private HingeProbe() {}

    static SpanGeometry probe(Activity activity, Rect feature, boolean spanPreviewEnabled) {
        if (Build.VERSION.SDK_INT < 30) return SpanGeometry.NONE;
        try {
            Rect window = activity.getWindowManager().getCurrentWindowMetrics().getBounds();
            int width = window.width();
            int height = window.height();
            SpanGeometry folding = feature == null ? SpanGeometry.NONE
                    : SpanGeometry.of(width, height, feature.left, feature.top,
                            feature.right, feature.bottom);
            if (SpanPolicy.verticalHinge(folding)) return folding;

            Display display = activity.getDisplay();
            SpanGeometry table = SpanGeometry.NONE;
            if (display != null) {
                Point real = new Point();
                display.getRealSize(real);
                table = DuoHingeTable.geometry(Build.MANUFACTURER, Build.MODEL,
                        real.x, real.y, width, height);
            }
            return SpanPreviewPolicy.geometry(spanPreviewEnabled, width, height, table);
        } catch (RuntimeException ignored) {
            return SpanGeometry.NONE;
        }
    }
}
