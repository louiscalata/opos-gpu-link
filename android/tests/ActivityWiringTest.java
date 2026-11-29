package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Source audit of MainActivity dialog cleanup, Send state saving and scroll restore. */
public final class ActivityWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String destroy = between(source, "protected void onDestroy()", "super.onDestroy();");
        require(destroy, "if (settingsDialog != null) settingsDialog.dismiss();");
        require(destroy, "for (Dialog alert : openAlerts) alert.dismiss();");
        String alert = between(source, "private AlertDialog showAlert(", "dialog.show();");
        require(alert, "openAlerts.add(dialog);");
        require(alert, "openAlerts.remove(dialog)");

        String send = between(source, ".putBoolean(PREF_UNRESOLVED_ASK, true).commit()) {",
                "client.post(body);");
        if (send.contains("throw new IOException")) {
            throw new AssertionError("A Send-state save failure is reported as an uncertain POST");
        }
        require(send, "error.setText(R.string.compose_not_sent);");
        String notSent = send.substring(0, send.indexOf("try {"));
        require(notSent, ".putBoolean(PREF_UNRESOLVED_ASK, false).apply();");
        if (!notSent.replaceAll("\\s+", "").endsWith("});return;}")) {
            throw new AssertionError("Send continues to the POST after its state was not saved");
        }
        require(notSent, "sendSaveFailedWhileHidden = true;");
        String start = between(source, "protected void onStart()", "static boolean isResumed()");
        require(start, "Toast.makeText(this, R.string.compose_not_sent, Toast.LENGTH_LONG).show();");

        String accepted = between(source, "private void rememberStarts(", "private void hideKeyboard()");
        require(accepted, "if (!retrying) { revealQuestionHeadline = true;");
        String restore = between(source, "private void restorePageAnchor(", "resultsScroll.post(apply);");
        require(restore, "revealQuestionHeadline = false; if (anchor == null");
        require(restore, "new PageScrollAnchor.Restore(anchor.scrollY, revealHeadline);");
        require(restore, "restore.next(resultsScroll.getScrollY(), next, headlineTop, coverMode, headlineShown)");
        require(restore, "if (next == PageScrollAnchor.Restore.SKIP) return;");
        System.out.println("ActivityWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.replaceAll("\\s+", "").contains(text.replaceAll("\\s+", ""))) {
            throw new AssertionError("Missing " + text);
        }
    }
}
