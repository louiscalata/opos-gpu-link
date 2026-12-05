package os.opos.launcher;

final class PairingSheetModelTest {
    public static void main(String[] args) {
        PairingSheetModel sheet = PairingSheetModel.create("482913", "Pair with M5 Pro MacBook Pro?",
                "Check that the same code is on the computer", "If allowed, this PC can see what you ask the GPU model and keeps a copy of the model file.", "Allow", "Not now");
        equal("Pair with M5 Pro MacBook Pro?", sheet.title);
        equal("482 913", sheet.code);
        equal("Check that the same code is on the computer", sheet.instruction);
        equal("If allowed, this PC can see what you ask the GPU model and keeps a copy of the model file.", sheet.notice);
        equal("Allow", sheet.allow);
        equal("Not now", sheet.notNow);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
