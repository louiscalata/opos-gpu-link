package os.opos.launcher;

import static os.opos.launcher.DeviceProfile.Posture.*;

public final class DeviceProfileTest {
    public static void main(String[] args) {
        eq(DeviceProfile.Kind.FLIP6_COVER, identify(374, 360, CLOSED, false));
        eq(DeviceProfile.Kind.FLIP6_INNER, identify(411, 1006, OPENED, false));
        eq(DeviceProfile.Kind.FLIP6_INNER, identify(1006, 411, OTHER, false));
        eq(DeviceProfile.Kind.FOLD8_OUTER, identify(555, 876, CLOSED, false));
        eq(DeviceProfile.Kind.FOLD8_INNER, identify(1088, 821, OPENED, false));
        eq(DeviceProfile.Kind.GENERIC, identify(1088, 821, CLOSED, false));
        eq(DeviceProfile.Kind.GENERIC, identify(555, 876, OPENED, false));
        eq(DeviceProfile.Kind.GENERIC, identify(0, 876, UNKNOWN, false));
        // The same window sizes use the default page on a regular phone.
        eq(DeviceProfile.Kind.GENERIC, identify(411, 1006, UNKNOWN, false));
        eq(DeviceProfile.Kind.GENERIC, identify(555, 876, UNKNOWN, false));
        eq(DeviceProfile.Kind.GENERIC, identify(1088, 821, UNKNOWN, false));
        // A system hinge sensor can identify foldable hardware before a feature arrives.
        eq(DeviceProfile.Kind.FLIP6_INNER, identify(360, 840, UNKNOWN, true));
        eq(DeviceProfile.Kind.FOLD8_OUTER, identify(555, 876, UNKNOWN, true));
        eq(DeviceProfile.Kind.FOLD8_INNER, identify(1088, 821, UNKNOWN, true));
        System.out.println("DeviceProfileTest: OK");
    }

    private static DeviceProfile.Kind identify(int w, int h, DeviceProfile.Posture posture,
                                               boolean hingeSensor) {
        return DeviceProfile.identify(w, h, 2.25f, 1f, posture, null, hingeSensor).kind;
    }

    private static void eq(Object expected, Object actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
