package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ComputerHandoffTest {
    public static void main(String[] args) throws Exception {
        Map<String, Boolean> ready = Map.of("gpu", true, "g1", true, "g2", false, "phone", true);
        List<String> shown = List.of("phone", "gpu", "g1", "g2");
        // Linked while the phone is still answering: ask the ready computer lanes.
        check(ComputerHandoff.inFlightPanes(true, "Q", "", true, Set.of("phone"), shown, ready)
                .equals(List.of("gpu", "g1")));
        // Phone already finished: keep its answer, ask nothing.
        check(ComputerHandoff.inFlightPanes(true, "Q", "", false, Set.of("phone"), shown, ready).isEmpty());
        // Never twice for the same question.
        check(ComputerHandoff.inFlightPanes(true, "Q", "Q", true, Set.of("phone"), shown, ready).isEmpty());
        // The computer already had the question.
        check(ComputerHandoff.inFlightPanes(true, "Q", "", true, Set.of("phone", "gpu"), shown, ready).isEmpty());
        // Not linked, or no question.
        check(ComputerHandoff.inFlightPanes(false, "Q", "", true, Set.of("phone"), shown, ready).isEmpty());
        check(ComputerHandoff.inFlightPanes(true, "", "", true, Set.of("phone"), shown, ready).isEmpty());
        check(ComputerHandoff.inFlightPanes(true, "Q", "", true, Set.of(), shown, ready).isEmpty());

        long now = 10_000_000L;
        HistoryStore.Issue old = new HistoryStore.Issue("1", now - ComputerHandoff.SESSION_MS - 1, "Old", "",
                "", List.of(new HistoryStore.Lane("phone", "Phone", "NVIDIA", "on this phone", "done", "Old answer", 1)));
        HistoryStore.Issue recent = new HistoryStore.Issue("2", now - 60_000L, "What is CUDA?", "", "",
                List.of(new HistoryStore.Lane("phone", "Phone", "NVIDIA", "on this phone", "done", "A GPU platform.", 1)));
        check(ComputerHandoff.sessionAnchor(List.of(old, recent), now) == recent);
        check(ComputerHandoff.sessionAnchor(List.of(old), now) == null);
        check(ComputerHandoff.sessionAnchor(null, now) == null);

        String wire = ComputerHandoff.wire("And Vulkan?", recent, List.of(old, recent));
        check(wire.startsWith("Earlier in this conversation:"));
        check(wire.contains("What is CUDA?") && wire.contains("A GPU platform."));
        check(wire.endsWith("And Vulkan?"));
        check(!wire.contains("Old answer"));
        check("Solo".equals(ComputerHandoff.wire("Solo", null, List.of())));

        check(ComputerHandoff.handedOff("gpu", wire.replace("\r", ""), Set.of("gpu"), wire));
        check(!ComputerHandoff.handedOff("phone", wire, Set.of("gpu"), wire));
        check(!ComputerHandoff.handedOff("gpu", "Other", Set.of("gpu"), wire));
        check(!ComputerHandoff.handedOff("gpu", wire, Set.of("gpu"), ""));

        check(ComputerHandoff.continueSession(true, true, false));
        check(!ComputerHandoff.continueSession(true, false, false));
        check(!ComputerHandoff.continueSession(false, true, false));
        check(!ComputerHandoff.continueSession(true, true, true));

        check("Answering · Moved from phone".equals(ComputerHandoff.label("Answering", "Moved from phone")));
        check("Answering · Moved from phone".equals(
                ComputerHandoff.label("Answering · Moved from phone", "Moved from phone")));
        check("Moved from phone".equals(ComputerHandoff.label("", "Moved from phone")));

        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        require(source, "handOffToComputer(data);");
        require(source, "markHandoff(article, pane, view);");
        require(source, "ComputerHandoff.handedOff(paneName, answerQuestion, handoffPanes, handoffWire)");
        require(source, "if (sent && !failedOnly) lastAskUnplugged = !computerConnected;");
        require(source, "ComputerHandoff.continueSession(computerLinkLive(snapshot), lastAskUnplugged,");
        String strings = Files.readString(Path.of("app/src/main/res/values/strings.xml"));
        require(strings, "<string name=\"moved_from_phone\">Moved from phone</string>");
        System.out.println("ComputerHandoffTest: OK");
    }

    private static void require(String source, String needle) {
        if (!source.contains(needle)) throw new AssertionError("missing: " + needle);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
