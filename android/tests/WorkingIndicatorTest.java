package os.opos.launcher;

public final class WorkingIndicatorTest {
    public static void main(String[] args) throws Exception {
        check(WorkingIndicator.working("Streaming…"), "streaming works");
        check(WorkingIndicator.working("Thinking…"), "thinking works");
        check(WorkingIndicator.working("  Streaming…"), "leading space");
        for (String s : new String[] {null, "", "Paused — will continue when the MacBook is back",
                "Done 28.4 s", "Done", "Stopped", "Failed — model stopped", "Waiting for its turn…",
                "Ready to ask", "Not asked this time", "streaming"}) {
            check(!WorkingIndicator.working(s), "not working: " + s);
        }
        equal("Working...", WorkingIndicator.display("Streaming…"));
        equal("Working...", WorkingIndicator.display("Thinking…"));
        equal("Paused", WorkingIndicator.display("Paused"));
        equal("Working", WorkingIndicator.spoken("  Streaming…  ", 0));
        equal("Working, 1 word", WorkingIndicator.spoken("Streaming…", 1));
        equal("Working, 12 words", WorkingIndicator.spoken("  Streaming…  ", 12));
        equal("Working, 7 words", WorkingIndicator.spoken("Thinking…", 7));
        equal("Working", WorkingIndicator.spoken("Thinking…", -4));
        equal("", WorkingIndicator.spoken(null, 5));
        equal("", WorkingIndicator.spoken("   ", 5));
        for (String s : new String[] {"Streaming paused", "Streaming failed", "Thinking stopped",
                "Streaming… paused"}) {
            check(!WorkingIndicator.working(s), "qualified label is not live: " + s);
        }
        System.out.println("WorkingIndicatorTest OK");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
