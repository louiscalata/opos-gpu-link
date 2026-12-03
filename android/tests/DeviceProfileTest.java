package os.opos.launcher;

public final class DeviceProfileTest {
    public static void main(String[] args) {
        eq(DeviceProfile.Kind.FLIP6_COVER, identify(374, 360, DeviceProfile.Posture.CLOSED,
                "SM-F741U"));
        eq(DeviceProfile.Kind.FLIP6_INNER, identify(411, 1006, DeviceProfile.Posture.OPENED,
                "SM-F741U"));
        eq(DeviceProfile.Kind.FOLD8_OUTER, identify(555, 876, DeviceProfile.Posture.CLOSED,
                "SM-F971U"));
        eq(DeviceProfile.Kind.FOLD8_INNER, identify(1088, 821, DeviceProfile.Posture.OPENED,
                "SM-F971U"));
        eq(DeviceProfile.Kind.GENERIC, identify(1088, 821, DeviceProfile.Posture.CLOSED,
                "SM-F971U"));
        eq(DeviceProfile.Kind.GENERIC, identify(555, 876, DeviceProfile.Posture.OPENED,
                "SM-F971U"));
        eq(DeviceProfile.Kind.FOLD8_OUTER, identify(555, 876, DeviceProfile.Posture.CLOSED,
                "Fold8"));
        eq(DeviceProfile.Kind.GENERIC, identify(0, 876, DeviceProfile.Posture.UNKNOWN,
                "SM-F971U"));
        eq(DeviceProfile.Kind.FLIP6_INNER, identify(360, 840, DeviceProfile.Posture.UNKNOWN,
                "SM-F741U"));
        eq(DeviceProfile.Kind.GENERIC, identify(360, 840, DeviceProfile.Posture.UNKNOWN,
                "Other"));
        System.out.println("DeviceProfileTest: OK");
    }

    private static DeviceProfile.Kind identify(int w, int h, DeviceProfile.Posture posture,
                                               String model) {
        return DeviceProfile.identify(w, h, 2.25f, posture, model).kind;
    }

    private static void eq(Object expected, Object actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
