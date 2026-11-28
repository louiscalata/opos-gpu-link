package os.opos.launcher;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class CompactHeaderStatusTest {
    public static void main(String[] args) {
        // The real gpu_paused string from strings.xml.
        String paused = "Paused. Resumes when the computer is back.";
        equal("This phone: Working... · MacBook: Paused",
                CompactHeaderStatus.line("This phone", "Streaming…", "MacBook",
                        paused, paused));
        equal("This phone: Working... · MacBook: Working...",
                CompactHeaderStatus.line("This phone", "Thinking…", "MacBook",
                        "Streaming…", paused));
        equal("This phone: Ready · MacBook: Waiting for the MacBook",
                CompactHeaderStatus.line("This phone", "Ready", "MacBook",
                        "Waiting for the MacBook", paused));
        Map<String, String> states = new HashMap<>();
        states.put("m1", "Streaming…");
        states.put("g1", paused);
        equal("Streaming…", CompactHeaderStatus.selectedState(
                Arrays.asList("g1", "m1"), states, false, "Not asked this time", "Checking…"));
        equal(paused, CompactHeaderStatus.selectedState(
                Arrays.asList("g1", "m1"), states, true, "Not asked this time", "Checking…"));
        equal("Not asked this time", CompactHeaderStatus.selectedState(
                Arrays.asList("g1"), states, false, "Not asked this time", "Checking…"));
        equal("Checking…", CompactHeaderStatus.selectedState(
                Arrays.asList("gpu"), states, true, "Not asked this time", "Checking…"));
        System.out.println("CompactHeaderStatusTest: OK");
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
