package os.opos.launcher;

import android.view.Gravity;

public final class SpanDialogPlacementTest {
    public static void main(String[] args) {
        for (int height : new int[]{1800, 1732}) {
            SpanGeometry duo = DuoHingeTable.geometry("Microsoft", "Surface Duo",
                    2784, 1800, 2784, height);
            checkPane(duo, 1350, 1434);
        }

        SpanGeometry duo2 = DuoHingeTable.geometry("Microsoft", "Surface Duo 2",
                2754, 1892, 2754, 1892);
        checkPane(duo2, 1344, 1410);

        SpanDialogPlacement original = new SpanDialogPlacement(-2, 12, Gravity.CENTER);
        check(original.equals(SpanDialogPlacement.fit(SpanGeometry.NONE, 1350, -2, 40,
                12, Gravity.CENTER)));
        check(original.equals(SpanDialogPlacement.fit(duo2, 1344, -2, 40, 12, Gravity.CENTER)));
        System.out.println("SpanDialogPlacementTest: OK");
    }

    private static void checkPane(SpanGeometry geometry, int left, int right) {
        check(geometry.hingeLeft == left && geometry.hingeRight == right);
        for (int width : new int[]{0, -1, -2, 580, 2000}) {
            for (int gravity : new int[]{Gravity.CENTER, Gravity.BOTTOM, Gravity.TOP | Gravity.RIGHT}) {
                SpanDialogPlacement placement = SpanDialogPlacement.fit(geometry, geometry.windowW,
                        width, 40, 0, gravity);
                int expectedWidth = width <= 0 ? left - 80 : Math.min(width, left - 80);
                check(placement.width() == expectedWidth);
                check(placement.x() >= 40 && placement.x() + placement.width() <= left - 40);
                check(Math.abs(2 * placement.x() + placement.width() - left) <= 1);
                check(placement.gravity() == (Gravity.LEFT | (gravity & Gravity.VERTICAL_GRAVITY_MASK)));
            }
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
