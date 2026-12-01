package os.opos.launcher;

public final class ThumbBarPolicyTest {
    public static void main(String[] args) {
        equal(56, ThumbBarPolicy.heightDp(1f));
        equal(64, ThumbBarPolicy.heightDp(1.5f));
        equal(64, ThumbBarPolicy.heightDp(2f));
        equal(48, ThumbBarPolicy.touchTargetDp(40));
        equal(56, ThumbBarPolicy.touchTargetDp(56));
        equal("Ask", ThumbBarPolicy.label(ThumbBarPolicy.Destination.ASK));
        equal("Notes", ThumbBarPolicy.label(ThumbBarPolicy.Destination.NOTES));
        equal("Info", ThumbBarPolicy.label(ThumbBarPolicy.Destination.INFO));
        equal("Ask, selected", ThumbBarPolicy.accessibilityLabel(
                ThumbBarPolicy.Destination.ASK, true));
        equal("Notes", ThumbBarPolicy.accessibilityLabel(
                ThumbBarPolicy.Destination.NOTES, false));
        if (ThumbBarPolicy.Destination.values().length != 3) {
            throw new AssertionError("The thumb bar has exactly three destinations");
        }
        System.out.println("ThumbBarPolicyTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
