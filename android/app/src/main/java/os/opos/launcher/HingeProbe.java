package os.opos.launcher;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.util.Log;

import java.util.List;

/** Detects hinge geometry. */
final class HingeProbe {
    private static volatile SpanGeometry lastLoggedResult;

    private HingeProbe() {
    }

    static SpanGeometry probe(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < 30 || !activity.getPackageManager()
                .hasSystemFeature("com.microsoft.device.display.displaymask")) {
            return SpanGeometry.NONE;
        }

        try {
            Rect bounds = FoldingWindow.windowBounds(activity);
            Object mask = Class.forName("com.microsoft.device.display.DisplayMask")
                    .getMethod("fromResourcesRectApproximation", android.content.Context.class)
                    .invoke(null, activity);
            @SuppressWarnings("unchecked")
            List<Rect> rects = (List<Rect>) mask.getClass()
                    .getMethod("getBoundingRectsForRotation", int.class)
                    .invoke(mask, activity.getDisplay() == null ? 0 : activity.getDisplay().getRotation());
            if (rects != null) {
                for (Rect rect : rects) {
                    if (rect == null || rect.isEmpty()) continue;
                    SpanGeometry geometry = SpanGeometry.of(bounds.width(), bounds.height(),
                            rect.left - bounds.left, rect.top - bounds.top,
                            rect.right - bounds.left, rect.bottom - bounds.top);
                    if (SpanPolicy.verticalHinge(geometry)) return logResult(geometry, "primary");
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The display-mask extension is optional.
        }
        return logResult(SpanGeometry.NONE, "none");
    }

    /** Logs only when the result changes; numbers and one word only, no device identifiers. */
    private static SpanGeometry logResult(SpanGeometry result, String kind) {
        if (lastLoggedResult == null || !lastLoggedResult.equals(result)) {
            if (result == SpanGeometry.NONE) {
                Log.d("OposSpan", "none");
            } else {
                Log.d("OposSpan", kind + " window " + result.windowW + "x" + result.windowH
                        + " hinge " + result.hingeLeft + "," + result.hingeTop + ","
                        + result.hingeRight + "," + result.hingeBottom);
            }
            lastLoggedResult = result;
        }
        return result;
    }
}
