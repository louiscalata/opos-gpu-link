package os.opos.launcher;

import android.view.Gravity;

record SpanDialogPlacement(int width, int x, int gravity) {
    static SpanDialogPlacement fit(SpanGeometry geometry, int windowWidth, int desiredWidth,
                                   int margin, int x, int gravity) {
        if (!SpanPolicy.verticalHinge(geometry) || windowWidth != geometry.windowW) {
            return new SpanDialogPlacement(desiredWidth, x, gravity);
        }
        int paneWidth = geometry.hingeLeft;
        int inset = Math.min(Math.max(0, margin), (paneWidth - 1) / 2);
        int available = paneWidth - 2 * inset;
        int width = desiredWidth <= 0 ? available : Math.min(desiredWidth, available);
        int vertical = gravity & Gravity.VERTICAL_GRAVITY_MASK;
        return new SpanDialogPlacement(width, (paneWidth - width) / 2, Gravity.LEFT | vertical);
    }
}
