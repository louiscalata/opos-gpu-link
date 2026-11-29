package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** Host audit of MainActivity dialog cleanup and Send state saving. */
public final class ActivityWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String destroy = between(source, "protected void onDestroy()", "super.onDestroy();");
        require(destroy, "if (settingsDialog != null) settingsDialog.dismiss();");
        require(destroy, "for (Dialog alert : new ArrayList<>(openAlerts)) alert.dismiss();");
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
        if (!Pattern.compile("\\}\\);\\s*return;\\s*\\}\\s*$").matcher(notSent).find()) {
            throw new AssertionError("Send continues to the POST after its state was not saved");
        }
        String restore = between(source, "private void restorePageAnchor(", "resultsScroll.post(apply);");
        require(restore, "new PageScrollAnchor.Restore(anchor.scrollY, headlineChanged);");
        require(restore, "next = restore.next(resultsScroll.getScrollY(), next, headlineTop, coverMode, headlineShown);");
        require(restore, "if (next < 0) return;");
        String headline = between(source, "private void setQuestionHeadline(", "keepCoverHeadlineOnScreen();");
        require(headline, "if (view == question) headlineChanged = true;");
        System.out.println("ActivityWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }
}
