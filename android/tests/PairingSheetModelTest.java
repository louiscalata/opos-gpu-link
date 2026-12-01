package os.opos.launcher;

final class PairingSheetModelTest {
    public static void main(String[] args) {
        PairingSheetModel cover = PairingSheetModel.create(
                "M5 Pro MacBook Pro", "482913", 374, 360, 1.5f);
        equal("Pair with M5 Pro MacBook Pro?", cover.title);
        equal("482 913", cover.code);
        equal("Check that the same code is on the computer", cover.instruction);
        equal("Allow", cover.allow);
        equal("Not now", cover.notNow);
        check(cover.coverFit);
        check(!PairingSheetModel.create("A computer with a very long device name", "482913",
                374, 360, 1.5f).coverFit);
        check(!PairingSheetModel.create("Computer", "482913", 374, 240, 1f).coverFit);
        check(PairingSheetModel.fitsCover(374, 360, 1.5f,
                PairingSheetModel.COVER_CODE_SP, "482 913", "MacBook"));
        check(!PairingSheetModel.fitsCover(374, 360, 1.5f,
                PairingSheetModel.COVER_CODE_SP, "482 913", "An unusually long computer label"));
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
