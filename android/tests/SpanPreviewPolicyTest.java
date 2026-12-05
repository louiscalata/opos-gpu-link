package os.opos.launcher;

public final class SpanPreviewPolicyTest {
    public static void main(String[] args) {
        check(SpanPreviewPolicy.enabled(true, true, "duo"));
        check(!SpanPreviewPolicy.enabled(false, true, "duo"));
        check(!SpanPreviewPolicy.enabled(true, false, "duo"));
        check(!SpanPreviewPolicy.enabled(true, true, "other"));
        check(!SpanPreviewPolicy.enabled(true, true, null));
        check(SpanPreviewPolicy.singleEnabled(true, true, "single"));
        check(!SpanPreviewPolicy.singleEnabled(false, true, "single"));
        check(!SpanPreviewPolicy.singleEnabled(true, false, "single"));
        check(!SpanPreviewPolicy.singleEnabled(true, true, "duo"));
        check(SpanPreviewPolicy.singleProfilePreview(true, 1350, 1800));
        check(!SpanPreviewPolicy.singleProfilePreview(true, 1350, 1732));
        check(!SpanPreviewPolicy.singleProfilePreview(true, 2784, 1800));
        check(SpanPreviewPolicy.profilePreview(true, 2784));
        check(!SpanPreviewPolicy.profilePreview(true, 2783));
        check(!SpanPreviewPolicy.profilePreview(true, 1350));
        check(!SpanPreviewPolicy.profilePreview(false, 2784));

        DesignTokens.active = DesignTokens.OPTION_C;
        for (boolean debuggable : new boolean[]{false, true}) {
            boolean preview = SpanPreviewPolicy.enabled(debuggable, true, "duo");
            DeviceProfile emulator = DeviceProfile.identify(635, 847, 340f / 160f,
                    DeviceProfile.Posture.UNKNOWN, "sdk_gphone64_x86_64",
                    SpanPreviewPolicy.profilePreview(preview, 2784));
            check(emulator.kind == (debuggable ? DeviceProfile.Kind.DUO_PANEL
                    : DeviceProfile.Kind.GENERIC));
            check(DeviceProfile.identify(635, 847, 340f / 160f,
                    DeviceProfile.Posture.UNKNOWN, "sdk_gphone64_x86_64",
                    SpanPreviewPolicy.profilePreview(preview, 1350)).kind
                    == DeviceProfile.Kind.GENERIC);
            boolean single = SpanPreviewPolicy.singleEnabled(debuggable, true, "single");
            check(DeviceProfile.identify(635, 847, 340f / 160f,
                    DeviceProfile.Posture.UNKNOWN, "sdk_gphone64_x86_64",
                    SpanPreviewPolicy.singleProfilePreview(single, 1350, 1800)).kind
                    == (debuggable ? DeviceProfile.Kind.DUO_PANEL : DeviceProfile.Kind.GENERIC));
            equal(SpanGeometry.NONE, SpanPreviewPolicy.geometry(single, 1350, 1800,
                    SpanGeometry.NONE));
            DeviceProfile real = DeviceProfile.identify(635, 847, 340f / 160f,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            check(real.kind == DeviceProfile.Kind.DUO_PANEL);
        }
        check(DeviceProfile.identify(635, 847, 340f / 160f,
                DeviceProfile.Posture.UNKNOWN, "sdk_gphone64_x86_64",
                SpanPreviewPolicy.enabled(true, true, "other")).kind == DeviceProfile.Kind.GENERIC);
        DesignTokens.active = null;
        check(DeviceProfile.identify(635, 847, 340f / 160f,
                DeviceProfile.Posture.UNKNOWN, "sdk_gphone64_x86_64", true).kind
                == DeviceProfile.Kind.GENERIC);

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
