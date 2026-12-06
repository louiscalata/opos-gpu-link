package os.opos.launcher;

/**
 * Copy that can mean a computer other than the paired one says "computer", so the paired computer's
 * noun never replaces it: a paired Mac must not turn "requests from new computers" into "new Mac
 * requests", and the saved computer may have just changed.
 */
final class AnyComputerCopyTest {
    public static void main(String[] args) throws Exception {
        expect("pairing_closed", "Requests from new computers are paused. You can allow pairing again.");
        expect("forget_pc_changed", "The saved computer changed. Check the details and try again.");
        System.out.println("AnyComputerCopyTest: OK");
    }

    private static void expect(String name, String text) throws Exception {
        String shown = TestStrings.string(name);
        if (!shown.equals(text)) throw new AssertionError(name + ": " + shown);
        for (String noun : new String[] {"MacBook", "Mac", "PC", "computer"}) {
            if (!ComputerWords.apply(shown, noun).equals(shown)) {
                throw new AssertionError(name + " should not change for a paired " + noun);
            }
        }
    }
}
