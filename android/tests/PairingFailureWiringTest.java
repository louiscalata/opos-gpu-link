package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit: a pairing failure stays on the error line until the user acts or a new request arrives. */
public final class PairingFailureWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String poll = between(source, "reconcileUncertain(data);", "renderPairing(link);");
        require(poll, "setIfChanged(error, pairingFailure);");
        if (poll.contains("setIfChanged(error, \"\");")) {
            throw new AssertionError("Status poll wipes the pairing failure");
        }

        String render = between(source, "private void renderPairing(", "if (becamePending) {");
        require(render, "pairingFailure = finalProblem;");
        require(between(source, "if (becamePending) {", "hideKeyboard();"), "pairingFailure = \"\";");

        require(between(source, "reconnect.setOnClickListener(", "reconnect.setEnabled(false);"),
                "pairingFailure = \"\";");
        require(between(source, "private void retryLane(", "network.execute("),
                "pairingFailure = \"\";");
        require(between(source, "private void sendAction(", "network.execute("),
                "pairingFailure = \"\";");
        System.out.println("PairingFailureWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }
}
