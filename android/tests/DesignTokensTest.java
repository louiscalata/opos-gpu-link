package os.opos.launcher;

public final class DesignTokensTest {
    public static void main(String[] args) {
        DesignTokens look = DesignTokens.forId("b");
        check(look != null, "option b is registered");
        check(DesignTokens.forId("") == null && DesignTokens.forId("other") == null, "unknown ids keep the current look");
        UiPalette current = new UiPalette(UiPalette.Theme.DARK);
        try {
            DesignTokens.active = look;
            equal(look.paper, current.paper());
            equal(look.ink, current.ink());
            equal(look.label, current.label());
            equal(look.ok, current.ok());
            equal(look.error, current.error());
            equal(look.surface, current.surface());
            equal(look.hairline, current.doneEdge());
            equal(look.selectionFill, current.selectionFill(true));
            equal(look.selectionText, current.selectionText(true));
            equal(look.light, current.light());
        } finally {
            DesignTokens.active = null;
        }
        equal(UiPalette.BLACK, current.paper());
        equal(UiPalette.OK_DARK, current.doneEdge());
        text(look.ink, look.paper, "ink on paper");
        text(look.ink, look.surface, "ink on card");
        text(look.ink, look.raised, "ink on dock");
        text(look.label, look.paper, "label on paper");
        text(look.label, look.surface, "label on card");
        text(look.label, look.raised, "label on dock");
        text(look.ok, look.paper, "status green on paper");
        text(look.ok, look.surface, "status green on card");
        text(look.error, look.paper, "error on paper");
        text(look.error, look.surface, "error on card");
        text(look.selectionText, look.selectionFill, "selected tab");
        check(UiPalette.contrast(look.stroke, look.paper) >= UiPalette.MIN_STROKE_CONTRAST, "control stroke " + UiPalette.contrast(look.stroke, look.paper));
        check(UiPalette.contrast(DesignTokens.ICON[2], DesignTokens.ICON[0]) >= 3.0, "icon accent");
        check(UiPalette.contrast(DesignTokens.ICON[1], DesignTokens.ICON[0]) >= 3.0, "icon mark");
        for (String color : look.colors()) check(UiPalette.allowedHex(color), "allowed " + color);
        System.out.println("DesignTokensTest OK");
    }

    private static void text(String fg, String bg, String name) {
        double ratio = UiPalette.contrast(fg, bg);
        System.out.printf("CONTRAST b %s %s on %s = %.2f%n", name, fg, bg, ratio);
        check(ratio >= UiPalette.MIN_TEXT_CONTRAST, name + " " + ratio);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
