package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit of cover view wiring; TalkBack and layout still need an installed phone check. */
public final class CoverStatusWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String compact = between(source, "if (compactLayout) {", "updateCompactLaneStatus();");
        require(compact, "status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE)");

        String cover = between(source, "private void applyCoverChrome()",
                "private void reserveCoverActionRow(");
        require(cover, "status.setMinLines(1)");
        require(cover, "coverTextHeight(status, 1)");
        require(cover, "coverTextHeight(status, 2)");
        require(cover, "status.setVisibility(View.VISIBLE)");
        require(cover, "status.setMaxLines(chrome.statusLines)");
        if (cover.contains("status.setVisibility(View.GONE)")) {
            throw new AssertionError("Cover connection announcement is hidden");
        }

        String measure = between(source, "private int coverTextHeight(",
                "private void reserveCoverActionRow(");
        require(measure, "StaticLayout.Builder.obtain");
        require(measure, ".setBreakStrategy(view.getBreakStrategy())");
        require(measure, ".setHyphenationFrequency(view.getHyphenationFrequency())");
        if (measure.contains("view.getHeight()") || measure.contains("view.getMeasuredHeight()")) {
            throw new AssertionError("Cover text height depends on a previous view layout");
        }
        require(cover, "addOnGlobalLayoutListener(this::fitCoverAnswer)");
        String fit = between(source, "private void fitCoverAnswer()",
                "private void syncErrorVisibility()");
        require(fit, "ensureCoverScrollRange()");
        require(fit, "coverAnswerLayout(answer, room)");
        require(fit, "layout.getBottomPadding()");
        require(fit, "answer.getTextSize()");
        require(fit, "answer.getTypeface()");
        if (fit.contains("getLineHeight()")) {
            throw new AssertionError("Cover answer fit ignores the rendered line heights");
        }

        String headline = between(source, "private void setQuestionHeadline(",
                "private int questionSizeSp(");
        require(headline, "view == question && textChanged");
        String restore = between(source, "private void restorePageAnchor(",
                "private void plainArticle(");
        require(restore, "boolean newQuestion = coverRestPending;");
        require(restore, "coverRestPending = false;");
        if (restore.indexOf("coverRestPending = false;") < restore.indexOf("Runnable apply =")) {
            throw new AssertionError("Cover rest was consumed before layout");
        }
        require(restore, "coverMode, headlineShown, newQuestion)");
        require(restore, "generation != pageAnchorRestoreGeneration");
        require(restore, "resultsScroll.getScrollY() != restedY[0]");
        require(restore, "addOnPreDrawListener(");
        require(restore, "CoverScreenPolicy.awaitsScrollRange(");
        require(restore, "apply.run()");
        require(between(source, "private void reconcileUncertain(", "private void resetAskTracking("),
                "rememberStarts(");
        require(between(source, "boolean bound = sentQuestion", "private void rememberStarts("),
                "rememberStarts(updated,");
        require(between(source, "private void rememberStarts(", "private void hideKeyboard()"),
                "coverRestPending = true;");
        require(fit, "CoverScreenPolicy.answerRoom(");
        require(fit, "text != fittedCoverText");
        String article = between(source, "private PaneViews prepareArticle(",
                "private void watchArticleLabels(");
        require(article, "expandArticle(pane)");
        require(article, "answerView.setOnClickListener(open)");
        String arrange = between(source, "private void arrangeCoverArticles()",
                "private void setCompactKeyboardMode(");
        require(arrange, "pane.answer.setTextIsSelectable(false)");
        if (arrange.indexOf("pane.answer.setClickable(true)")
                < arrange.indexOf("pane.answer.setTextIsSelectable(false)")) {
            throw new AssertionError("The cover answer preview lost its tap target");
        }
        require(between(source, "private int ensureCoverScrollRange()",
                "private StaticLayout coverAnswerLayout("), "content.setMinimumHeight(minimum)");
        require(between(source, "private StaticLayout coverAnswerLayout(",
                "private void fitCoverAnswer()"), "end = Math.min(text.length(), end * 2)");
        if (headline.contains(".post(") || headline.contains("scrollTo(")) {
            throw new AssertionError("A second scroll can race the anchor restore on a new question");
        }
        String refresh = between(source, "private void refreshCover()", "private void updateCoverMore()");
        String update = "PausedChip.applyCoverKicker(article.kicker, CoverScreenPolicy.kicker(pane, state),";
        require(refresh, update);
        String afterUpdate = refresh.substring(refresh.indexOf(update) + update.length());
        int end = afterUpdate.indexOf(");");
        if (end < 0 || afterUpdate.substring(end + 2).contains("article.kicker")) {
            throw new AssertionError("Cover refresh changes the kicker after applying its final style");
        }
        System.out.println("CoverStatusWiringTest: OK");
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
