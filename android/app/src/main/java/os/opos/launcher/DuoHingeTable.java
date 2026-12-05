package os.opos.launcher;

import java.util.Locale;

/** Surface Duo hinge fallback table. */
final class DuoHingeTable {
    private static final int DUO_TASKBAR_PX = 68;

    private DuoHingeTable() {}

    static boolean supports(String manufacturer, String model) {
        String normalized = normalize(model);
        return "microsoft".equals(normalize(manufacturer))
                && ("surface duo".equals(normalized) || "surface duo 2".equals(normalized));
    }

    static SpanGeometry geometry(String manufacturer, String model, int displayW, int displayH,
                                 int windowW, int windowH) {
        if (!supports(manufacturer, model) || displayW != windowW) return SpanGeometry.NONE;
        if ("surface duo".equals(normalize(model))) {
            if (displayW == 2784 && displayH == 1800
                    && windowH >= displayH - DUO_TASKBAR_PX && windowH <= displayH) {
                return SpanGeometry.of(windowW, windowH, 1350, 0, 1434, windowH);
            }
        } else if (displayW == 2754 && displayH == 1892 && windowH == displayH) {
            return SpanGeometry.of(windowW, windowH, 1344, 0, 1410, windowH);
        }
        return SpanGeometry.NONE;
    }

    private static String normalize(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }
}
