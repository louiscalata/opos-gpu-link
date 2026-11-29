package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Source audit of Android wiring for host-tested Send and scroll logic. */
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

        String retry = between(source, "if (retrying && !needsReconcile && retryChecked == null) {",
                "if (sentQuestion != null && !needsReconcile) {");
        require(retry, "JSONObject checked = client.getSnapshot();");
        String send = between(source, "if (sentQuestion != null && !needsReconcile) {",
                "if (sentQuestion != null) {");
        require(send, "SendState.Decision admission = sendState.admit(new SendState.Marker()");
        require(send, "error.setText(R.string.compose_not_sent);");
        require(send, "if (admission != SendState.Decision.ADMITTED)");
        require(send, "return false;");
        require(send, "attemptOwner = askMarkerOwner.admitted();");
        String posted = between(source, "JSONObject updated = AppControl.controlled(",
                "boolean bound = sentQuestion != null");
        require(posted, "if (submitted != null && !askMarkerOwner.owns(markerOwner)) return;");
        String failedPost = between(source, "JSONObject reconciled = refreshed;",
                "boolean uncertain = sentQuestion != null");
        require(failedPost, "if (submitted != null && !askMarkerOwner.owns(markerOwner)) return;");
        String saved = between(source, "protected void onSaveInstanceState(", "super.onSaveInstanceState(state);");
        require(saved, "state.putBoolean(\"not_sent\", sendState.notSent());");
        String created = between(source, "protected void onCreate(", "prompt.addTextChangedListener(");
        require(created, "sendState.restore(state.getBoolean(\"not_sent\", false));");
        String errorView = between(source, "private void applyErrorView()", "private void styleInfoError(");
        require(errorView, "if (sendState.notSent() && !askRecovery.unresolved())");
        String start = between(source, "protected void onStart()", "static boolean isResumed()");
        require(start, "askRecovery.syncUnknownMarker(");
        String snapshot = between(source, "private void showSnapshot(", "if (data.optBoolean(\"locked\"))");
        require(snapshot, "askRecovery.syncUnknownMarker(");

        String accepted = between(source, "private void rememberStarts(", "private void hideKeyboard()");
        require(accepted, "if (!retrying) { revealQuestionHeadline = true;");
        String restore = between(source, "private void restorePageAnchor(", "resultsScroll.post(apply);");
        require(restore, "if (anchor == null || resultsScroll == null) return;");
        require(restore, "revealQuestionHeadline = false;");
        require(restore, "new PageScrollAnchor.Restore(anchor.scrollY, revealHeadline)");
        require(restore, "restore.next(resultsScroll.getScrollY(), next, max, headlineTop,");
        require(restore, "if (next == PageScrollAnchor.Restore.SKIP) return;");
        String focus = between(source, "private void openComposeFocus(", "private void showFocusKeyboard(");
        require(focus, "focusErrorWanted = sendState.notSent() && !askRecovery.unresolved();");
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
