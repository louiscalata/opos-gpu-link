package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class PageScrollWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String listeners = between(source, "resultsScroll.setOnTouchListener(",
                "LinearLayout content = findViewById(R.id.content);");
        ordered(listeners, "pageReader.touch(true);", "resultsScroll.removeCallbacks(settleDeviceBand);",
                "pageReader.touch(false);", "scheduleDeviceBandSettle();",
                "if (pageReader.settles()) scheduleDeviceBandSettle();");
        String settle = between(source, "private void clearDeviceBand()", "private List<View> pageCards()");
        require(settle, "PageScrollAnchor.clearOfBand(current, bandBottom, max)");
        require(settle, "if (next != current) resultsScroll.scrollTo(0, next);");

        String fold = between(source, "public void onConfigurationChanged(",
                "private void applyCoverChrome()");
        require(fold, "foldPosition = foldSnapshot == null ? null : capturePageAnchor();");
        String carried = between(source, "PageScrollAnchor.Position carriedPosition = foldPosition;",
                "if (state != null && state.getBoolean(\"compose_focus\"");
        ordered(carried, "foldPosition = null;", "foldRestored = true;",
                "showSnapshot(carried);", "restorePageAnchor(carriedPosition, true);");

        String snapshot = between(source, "private void showSnapshot(JSONObject data)",
                "private static Map<String, AskRecoveryPolicy.Answer> askAnswers(");
        ordered(snapshot, "CoverScreenPolicy.showNewQuestion(", "revealCoverRun = false;",
                "renderAnswers(!newCoverQuestion);", "if (newCoverQuestion) keepCoverHeadlineOnScreen();");
        String remember = between(source, "private void rememberStarts(", "private void hideKeyboard()");
        ordered(remember, "if (!retrying) {", "revealCoverRun = true;");
        String stop = between(source, "protected void onStop()", "protected void onSaveInstanceState(");
        reject(stop, "latestQuestion = \"\";");
        String headline = between(source, "private void setQuestionHeadline(",
                "private int questionSizeSp()");
        reject(headline, "keepCoverHeadlineOnScreen();");

        String restore = between(source, "private void restorePageAnchor(",
                "private void plainArticle(");
        ordered(restore, "int restore = pageReader.nextRestore();",
                "if (pageReader.superseded(restore)) return;",
                "pageReader.target(anchor, yInScrollContent(card), card.getHeight(),");
        require(stop, "pageReader.nextRestore();");
        System.out.println("PageScrollWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Missing method boundary: " + start);
        return source.substring(from, to);
    }

    private static void ordered(String source, String... texts) {
        int position = 0;
        for (String text : texts) {
            int found = source.indexOf(text, position);
            if (found < 0) throw new AssertionError("Missing in order: " + text);
            position = found + text.length();
        }
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing: " + text);
    }

    private static void reject(String source, String text) {
        if (source.contains(text)) throw new AssertionError("Unexpected: " + text);
    }
}
