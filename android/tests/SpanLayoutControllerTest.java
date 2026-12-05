package os.opos.launcher;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

public final class SpanLayoutControllerTest {
    public static void main(String[] args) throws Exception {
        Context context = new Context();
        FrameLayout root = new FrameLayout(context);
        View screen = new View(context);
        View overlay = new View(context);
        View dock = new View(context);
        dock.setLayoutParams(new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        FrameLayout.LayoutParams screenParams = new FrameLayout.LayoutParams(-1, -1, -1);
        root.addView(screen, screenParams);
        FrameLayout.LayoutParams overlayParams = new FrameLayout.LayoutParams(-1, -1, -1);
        root.addView(overlay, overlayParams);
        int[] created = {0};
        SpanLayoutController controller = new SpanLayoutController(root, screen, () -> {
            created[0]++;
            return new View(context);
        });

        controller.sync(SpanGeometry.NONE, 340, 635, 847);
        check(!controller.spanned() && created[0] == 0 && root.getChildCount() == 2);
        check(screen.getLayoutParams() == screenParams && screenParams.width == -1);
        check(controller.contentWidthDp(635) == 635);

        SpanGeometry taskbar = DuoHingeTable.geometry("Microsoft", "Surface Duo", 2784, 1800, 2784, 1732);
        controller.sync(taskbar, 400, 1114, 693);
        controller.fitOverlay(overlay);
        check(controller.spanned() && root.getChildCount() == 3 && root.getChildAt(0) == screen);
        View stats = root.getChildAt(2);
        FrameLayout.LayoutParams right = (FrameLayout.LayoutParams) stats.getLayoutParams();
        check(screenParams.width == 1350 && screenParams.gravity == Gravity.LEFT);
        check(screenParams.width + (taskbar.hingeRight - taskbar.hingeLeft) == right.leftMargin);
        check(screenParams.width <= taskbar.hingeLeft && right.leftMargin >= taskbar.hingeRight);
        check(overlayParams.width == 1350 && overlayParams.gravity == (Gravity.TOP | Gravity.LEFT));
        checkDock(controller, dock, 1350, 0);
        check(right.leftMargin == 1434 && right.width == 1350 && right.height == -1);
        check(right.gravity == Gravity.LEFT);

        for (int density : new int[]{340, 400}) {
            int singleWidth = SpanPolicy.pxToDp(1350, density);
            int fullWidth = SpanPolicy.pxToDp(2784, density);
            int height = SpanPolicy.pxToDp(1732, density);
            int singleHeight = SpanPolicy.pxToDp(1800, density);
            controller.sync(SpanGeometry.NONE, density, singleWidth, singleHeight);
            controller.sync(taskbar, density, fullWidth, height);
            check(controller.layoutHeightDp() == singleHeight);
            int leftWidth = controller.contentWidthDp(fullWidth);
            check(leftWidth == singleWidth);
            DeviceProfile single = DeviceProfile.identify(singleWidth, singleHeight, density / 160f,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            DeviceProfile left = DeviceProfile.identify(leftWidth, controller.layoutHeightDp(), density / 160f,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            CoverScreenPolicy.Mode singleMode = pageMode(single);
            check(single.kind == left.kind && !CoverScreenPolicy.needsRecreate(singleMode, pageMode(left)));
            DeviceProfile full = DeviceProfile.identify(fullWidth, height, density / 160f,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            check(single.kind != full.kind || CoverScreenPolicy.needsRecreate(singleMode, pageMode(full)));
        }

        controller.sync(DuoHingeTable.geometry("Microsoft", "Surface Duo", 2784, 1800, 2784, 1800),
                400, 1114, 720);
        checkDock(controller, dock, 1350, 0);

        controller.sync(SpanGeometry.of(2784, 1800, 1349, 0, 1435, 1800), 400, 1114, 720);
        right = (FrameLayout.LayoutParams) stats.getLayoutParams();
        check(root.getChildAt(2) == stats && right.leftMargin == 1435 && right.width == 1349);

        controller.sync(SpanGeometry.NONE, 400, 540, 693);
        controller.sync(SpanGeometry.NONE, 400, 540, 693);
        check(controller.layoutHeightDp() == 720);
        controller.fitOverlay(overlay);
        check(!controller.spanned() && root.getChildCount() == 2 && stats.getParent() == null);
        check(screenParams.width == -1 && screenParams.gravity == -1);
        check(overlayParams.width == -1 && overlayParams.gravity == -1);
        checkDock(controller, dock, 0, 12);
        check(controller.contentWidthDp(540) == 540);

        controller.sync(taskbar, 340, 1310, 815);
        check(root.getChildCount() == 3 && root.getChildAt(2) == stats && created[0] == 1);
        checkPairingStaysInLeftPane(context);
        System.out.println("SpanLayoutControllerTest: OK");
    }

    private static void checkDock(SpanLayoutController controller, View dock,
                                  int hingeLeft, int rightInset) {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) dock.getLayoutParams();
        int leftInset = 20;
        SpanLayoutController.fitDock(dock, controller.leftWidthPx(0), leftInset, rightInset, 68);
        check(params.leftMargin == leftInset && params.rightMargin == rightInset && params.bottomMargin == 68);
        check(params.height == -2);
        if (hingeLeft > 0) {
            check(params.leftMargin + params.width == hingeLeft);
            check(params.gravity == (Gravity.BOTTOM | Gravity.LEFT));
        } else {
            check(params.width == -1 && params.gravity == Gravity.BOTTOM);
        }
    }

    private static CoverScreenPolicy.Mode pageMode(DeviceProfile profile) {
        return FormFactorLayoutPolicy.pageMode(profile, FormFactorLayoutPolicy.resolve(profile,
                profile.widthDp, profile.heightDp, 1f), 0);
    }

    /** The pairing sheet is bound after the first span sync, so it must fit when added later and on every sync. */
    private static void checkPairingStaysInLeftPane(Context context) throws Exception {
        FrameLayout root = new FrameLayout(context);
        View screen = new View(context);
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1, -1));
        SpanLayoutController controller = new SpanLayoutController(root, screen, () -> new View(context));
        controller.sync(DuoHingeTable.geometry("Microsoft", "Surface Duo", 2784, 1800, 2784, 1732),
                400, 1114, 693);
        View pairing = new View(context);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -1, -1);
        root.addView(pairing, params);
        controller.fitOverlay(pairing);
        check(params.width == 1350 && params.gravity == (Gravity.TOP | Gravity.LEFT));
        controller.sync(SpanGeometry.NONE, 400, 675, 693);
        controller.fitOverlay(pairing);
        check(params.width == -1 && params.gravity == -1);
        String source = java.nio.file.Files.readString(
                java.nio.file.Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        // One call where the sheet is bound and one in syncSpan.
        check(source.split("span\\.fitOverlay\\(pairing\\);", -1).length - 1 == 2);
        check(source.contains("if (span != null) span.fitOverlay(pairing);"));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
