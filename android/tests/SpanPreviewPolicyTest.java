package os.opos.launcher;

public final class SpanPreviewPolicyTest {
    public static void main(String[] args) {
        check(SpanPreviewPolicy.enabled(true, true, "duo"));
        check(!SpanPreviewPolicy.enabled(false, true, "duo"));
        check(!SpanPreviewPolicy.enabled(true, false, "duo"));
        check(!SpanPreviewPolicy.enabled(true, true, "other"));
        check(!SpanPreviewPolicy.enabled(true, true, null));

        SpanGeometry full = SpanGeometry.of(2784, 1800, 1350, 0, 1434, 1800);
        SpanGeometry taskbar = SpanGeometry.of(2784, 1732, 1350, 0, 1434, 1732);
        equal(full, preview(true, "duo", 2784, 1800, SpanGeometry.NONE));
        equal(taskbar, preview(true, "duo", 2784, 1732, SpanGeometry.NONE));
        equal(SpanGeometry.NONE, preview(false, "duo", 2784, 1800, SpanGeometry.NONE));
        equal(SpanGeometry.NONE, SpanPreviewPolicy.geometry(
                SpanPreviewPolicy.enabled(true, false, "duo"), 2784, 1800, SpanGeometry.NONE));
        equal(SpanGeometry.NONE, preview(true, "other", 2784, 1800, SpanGeometry.NONE));
        equal(SpanGeometry.NONE, preview(true, "duo", 2783, 1800, SpanGeometry.NONE));
        equal(SpanGeometry.NONE, preview(true, "duo", 2784, 1731, SpanGeometry.NONE));

        SpanGeometry real = SpanGeometry.of(2784, 1732, 1200, 0, 1300, 1732);
        equal(real, preview(true, "duo", 2784, 1732, real));
        SpanGeometry table = SpanGeometry.of(2754, 1892, 1344, 0, 1410, 1892);
        equal(table, preview(true, "duo", 2754, 1892, table));
        System.out.println("SpanPreviewPolicyTest: OK");
    }

    private static SpanGeometry preview(boolean debuggable, String extra, int width, int height,
                                        SpanGeometry observed) {
        return SpanPreviewPolicy.geometry(SpanPreviewPolicy.enabled(debuggable, true, extra),
                width, height, observed);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    private static void equal(SpanGeometry expected, SpanGeometry actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
