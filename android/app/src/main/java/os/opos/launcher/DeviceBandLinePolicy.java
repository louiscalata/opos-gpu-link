package os.opos.launcher;

/** Pure presentation decisions for the phone-to-computer band. */
final class DeviceBandLinePolicy {
    enum Rule { SOLID, DASHED, DOTTED }

    private DeviceBandLinePolicy() {}

    static Rule rule(DeviceLayoutPolicy.LinkState state) {
        if (state == DeviceLayoutPolicy.LinkState.PAUSED
                || state == DeviceLayoutPolicy.LinkState.CABLE_OUT) return Rule.DASHED;
        if (state == DeviceLayoutPolicy.LinkState.WAITING) return Rule.DOTTED;
        return Rule.SOLID;
    }

    static int statusLabel(DeviceLayoutPolicy.LinkState state) {
        return DeviceLayoutPolicy.linkLabel(state == DeviceLayoutPolicy.LinkState.CABLE_OUT
                ? DeviceLayoutPolicy.LinkState.PAUSED : state);
    }

    static int ruleColor(DeviceLayoutPolicy.LinkState state, UiPalette palette) {
        return UiPalette.argb(DeviceLayoutPolicy.linkColor(state, palette));
    }

    static int statusColor(DeviceLayoutPolicy.LinkState state, UiPalette palette) {
        return state == DeviceLayoutPolicy.LinkState.CONNECTED
                ? UiPalette.argb(palette.ok()) : ruleColor(state, palette);
    }

    static String description(String computer, String status, String phone) {
        return computer + ", " + status + ", " + phone;
    }

    record Fit(boolean stacked, int computerWidth, int statusLeft, int statusWidth,
            int phoneWidth) {}

    static Fit fit(int width, int computer, int status, int phone, int gap,
            int readableNameWidth, boolean preferFullNames) {
        return fit(width, computer, status, phone, gap, readableNameWidth, preferFullNames, status);
    }

    static Fit fit(int width, int computer, int status, int phone, int gap,
            int readableNameWidth, boolean preferFullNames, int widestStatus) {
        // Round the center column out by at most one pixel for equal side widths.
        int center = Math.min(width, status);
        center += (width - center) % 2;
        int side = (width - center) / 2;
        int nameSpace = side - 3 * gap;
        int longest = Math.max(computer, phone);
        int needed = preferFullNames ? longest : Math.min(longest, readableNameWidth);
        boolean stacked = (width - Math.min(width, widestStatus)) / 2 - 3 * gap < needed;
        int nameLimit = stacked ? width : nameSpace;
        return new Fit(stacked, Math.min(computer, nameLimit), side, center,
                Math.min(phone, nameLimit));
    }
}
