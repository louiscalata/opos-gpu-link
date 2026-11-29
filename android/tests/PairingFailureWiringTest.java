package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Host audit: MainActivity records each ended pairing request in PairingFailure, whose rules
 * PairingFailureTest checks. The snapshot writes the error line once, after renderPairing.
 */
public final class PairingFailureWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String poll = between(source, "reconcileUncertain(data);", "renderAnswers();");
        forbid(poll, "setIfChanged(error, \"\");");
        forbid(poll, "error.setText(");
        int pairing = poll.indexOf("renderPairing(link);");
        int write = poll.indexOf("setIfChanged(error, pairingFailure.errorLine(");
        if (pairing < 0 || write < pairing) {
            throw new AssertionError("The error line must be written after renderPairing");
        }

        String render = between(source, "private void renderPairing(",
                "private void applyPairingTypography(");
        require(render, "PairingPrompt.lapsed(lastPairingSeconds, pairingDecided)");
        require(render, "pairingFailure.ended(finalProblem);");
        forbid(render, "setIfChanged(error,");
        require(between(source, "if (becamePending) {", "hideKeyboard();"),
                "pairingFailure.clear();");
        require(between(source, "private void hidePairingUi(", "private void renderPairing("),
                "pairingFailure.clear();");
        require(between(source, "reconnect.setOnClickListener(", "reconnect.setEnabled(false);"),
                "pairingFailure.clear();");
        require(between(source, "private void pairingAction(", "sendAction(body, null, 0, false);"),
                "pairingDecided = true;");
        String retry = between(source, "private void retryLane(", "network.execute(");
        require(retry, "if (!automatic) {");
        require(retry, "pairingFailure.clear();");
        require(between(source, "private void sendAction(", "network.execute("),
                "pairingFailure.clear();");
        require(between(source, "private void postForget(", "network.execute("),
                "pairingFailure.clear();");
        System.out.println("PairingFailureWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("Start marker missing: " + start);
        if (source.indexOf(start, from + 1) >= 0) {
            throw new AssertionError("Start marker repeats: " + start);
        }
        int to = source.indexOf(end, from + start.length());
        if (to < 0) throw new AssertionError("End marker missing after " + start + ": " + end);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }

    private static void forbid(String source, String text) {
        if (source.contains(text)) throw new AssertionError("Unexpected " + text);
    }
}
