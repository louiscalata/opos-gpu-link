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
        String snapshot = between(source, "reconcileUncertain(data);", "renderAnswers();");
        forbid(snapshot, "setIfChanged(error, \"\");");
        forbid(snapshot, "error.setText(");
        int pairing = snapshot.indexOf("renderPairing(link);");
        int write = snapshot.indexOf("setIfChanged(error, pairingFailure.errorLine(");
        if (pairing < 0 || write < pairing) {
            throw new AssertionError("The error line must be written after renderPairing");
        }

        String render = between(source, "private void renderPairing(",
                "private void applyPairingTypography(");
        require(render, "pairingFailure.ended(");
        forbid(render, "setIfChanged(error,");
        require(between(render, "if (PairingPrompt.newRequest(", "lastPairingCode = formatted;"),
                "pairingFailure.clear();");
        require(between(source, "private void hidePairingUi(", "private void renderPairing("),
                "pairingFailure.clear();");
        require(between(source, "reconnect.setOnClickListener(", "reconnect.setEnabled(false);"),
                "pairingFailure.clear();");
        String retry = between(source, "private void retryLane(", "private void bindRetriedLane(");
        require(retry, "pairingFailure.retryErrorLine(");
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
