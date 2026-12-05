package os.opos.launcher;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import java.util.function.Supplier;

/** Confines the page to the left display and mounts a stats sibling on the right. */
final class SpanLayoutController {
    private final FrameLayout root;
    private final View screen;
    private final Supplier<View> createStats;
    private final int screenWidth;
    private final int screenGravity;
    private View stats;
    private SpanGeometry geometry = SpanGeometry.NONE;
    private int densityDpi;
    private int pageWidthDp;
    private int pageHeightDp;
    private int windowHeightDp;

    SpanLayoutController(FrameLayout root, View screen, Supplier<View> createStats) {
        this.root = root;
        this.screen = screen;
        this.createStats = createStats;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) screen.getLayoutParams();
        screenWidth = params.width;
        screenGravity = params.gravity;
    }

    boolean sync(SpanGeometry next, int density, int widthDp, int heightDp) {
        if (SpanPolicy.resolve(next, density) != SpanPolicy.Mode.SIDE_BY_SIDE) {
            next = SpanGeometry.NONE;
        }
        int leftWidthDp = SpanPolicy.contentWidthDp(next, density, widthDp);
        // A taskbar can change the height reported during a span without changing the pane.
        if (densityDpi != density || Math.abs(pageWidthDp - leftWidthDp) > 1
                || (next == SpanGeometry.NONE && !spanned() && windowHeightDp != heightDp)) {
            pageHeightDp = heightDp;
        }
        pageWidthDp = leftWidthDp;
        windowHeightDp = heightDp;
        densityDpi = density;
        if (next.equals(geometry)) return false;
        geometry = next;

        FrameLayout.LayoutParams page = (FrameLayout.LayoutParams) screen.getLayoutParams();
        page.width = spanned() && SpanPaneAssignment.paneFor(
                SpanPaneAssignment.Section.ANSWERS, SpanPolicy.Mode.SIDE_BY_SIDE)
                == SpanPaneAssignment.Pane.LEFT ? geometry.hingeLeft : screenWidth;
        page.gravity = spanned() ? Gravity.LEFT : screenGravity;
        screen.setLayoutParams(page);
        if (spanned()) {
            if (stats == null) stats = createStats.get();
            FrameLayout.LayoutParams right = new FrameLayout.LayoutParams(
                    SpanPaneMetrics.from(geometry).rightWidthPx,
                    FrameLayout.LayoutParams.MATCH_PARENT, Gravity.LEFT);
            right.leftMargin = geometry.hingeRight;
            if (stats.getParent() == null) root.addView(stats, right);
            else stats.setLayoutParams(right);
        } else if (stats != null) {
            root.removeView(stats);
        }
        return true;
    }

    boolean spanned() {
        return geometry != SpanGeometry.NONE;
    }

    SpanDialogPlacement placeWindow(int width, int margin, int x, int gravity) {
        return SpanDialogPlacement.fit(geometry, geometry.windowW, width, margin, x, gravity);
    }

    int leftWidthPx(int windowWidthPx) {
        return spanned() ? geometry.hingeLeft : windowWidthPx;
    }

    void fitOverlay(View overlay) {
        fitOverlay(overlay, SpanPaneAssignment.Section.COMPOSER);
    }

    void fitOverlay(View overlay, SpanPaneAssignment.Section section) {
        if (overlay == null) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
        int width = spanned() && SpanPaneAssignment.paneFor(section,
                SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT
                ? geometry.hingeLeft : FrameLayout.LayoutParams.MATCH_PARENT;
        int gravity = spanned() ? Gravity.TOP | Gravity.LEFT : -1;
        if (params.width == width && params.gravity == gravity) return;
        params.width = width;
        params.gravity = gravity;
        overlay.setLayoutParams(params);
        overlay.requestApplyInsets();
    }

    static void fitDock(View dock, int paneWidth, int left, int right, int bottom) {
        if (dock == null || !(dock.getLayoutParams() instanceof FrameLayout.LayoutParams params)) {
            return;
        }
        boolean spanned = paneWidth > 0;
        int width = spanned ? Math.max(0, paneWidth - left) : FrameLayout.LayoutParams.MATCH_PARENT;
        int gravity = spanned ? Gravity.BOTTOM | Gravity.LEFT : Gravity.BOTTOM;
        if (params.width == width && params.gravity == gravity && params.leftMargin == left
                && params.rightMargin == right && params.bottomMargin == bottom) return;
        params.width = width;
        params.gravity = gravity;
        params.leftMargin = left;
        params.rightMargin = right;
        params.bottomMargin = bottom;
        dock.setLayoutParams(params);
    }

    int layoutHeightDp() {
        return pageHeightDp;
    }

    int contentWidthDp(int windowWidthDp) {
        return SpanPolicy.contentWidthDp(geometry, densityDpi, windowWidthDp);
    }
}
