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
        if (measure.contains("view.getHeight()") || measure.contains("view.getMeasuredHeight()")) {
            throw new AssertionError("Cover text height depends on a previous view layout");
        }
        before(cover, "for (String pane : mountedPanes)", "retry.getVisibility() == View.VISIBLE");
        before(cover, "retryVisible = true", "CoverScreenPolicy.resultsMinDp(retryVisible)");
        before(cover, "updateCoverDock(available, dockChrome, laneMin, retryHeight)",
                "resultsScroll.post(this::revealCoverRetry)");
        require(cover, "if (!retry.isShown() || coverCancelledAnswerId.isEmpty())");
        require(cover, "addOnGlobalLayoutListener(this::applyCoverSpacePolicy)");
        require(cover, "bottomDock.isShown() && !coverDockInResults()");
        before(cover, "notesSheetState != NotesSheet.State.COLLAPSED\n"
                        + "                        || currentNotesSheetHeight() > notesCollapsedH()) return;",
                "resultsScroll.scrollTo(0, CoverScreenPolicy.retryScrollTop(");
        before(cover, "bottomDock.isLayoutRequested()", "bottomDock.getLocationInWindow(location)");
        before(cover, "CoverScreenPolicy.retryRevealViewportHeight(",
                "if (viewportHeight < retry.getHeight()) return;");
        before(cover, "if (viewportHeight < retry.getHeight()) return;",
                "resultsScroll.scrollTo(0, CoverScreenPolicy.retryScrollTop(");
        require(cover, "resultsScroll.scrollTo(0, CoverScreenPolicy.retryScrollTop(");
        require(cover, "CoverScreenPolicy.keepRetryRevealPending(");
        require(cover, "resultsScroll.setOnTouchListener(");
        before(cover, "resultsScroll.scrollTo(0, CoverScreenPolicy.retryScrollTop(",
                "scrollTop <= retryTop && retryBottom <= scrollTop + viewportHeight");
        String retry = between(source, "private void updateLaneRetry(",
                "if (autoPane != null && !acting && visible)");
        before(retry, "if (!verdict.retryVisible)", "if (coverMode && mountedPanes.contains(pane)");
        before(retry, "verdict.status == LaneHealth.Status.CANCELLED",
                "pendingCoverRetryReveal = button");
        before(retry, "coverCancelledAnswerId = cancelledCoverAnswer",
                "updateCoverDockParent(currentNotesSheetHeight() > notesCollapsedH())");

        String anchorGuard = between(source, "private boolean allowPageAnchorRestore()",
                "private void restorePageAnchor(");
        require(anchorGuard, "!coverCancelledAnswerId.isEmpty()");
        String restore = between(source, "private void restorePageAnchor(",
                "private void plainArticle(");
        require(restore, "Runnable apply = () ->");
        require(restore, "if (!allowPageAnchorRestore()) return;");
        require(restore, "resultsScroll.postDelayed(apply,");
        String headline = between(source, "private void revealCoverQuestion()",
                "private void syncErrorVisibility()");
        require(headline, "!coverCancelledAnswerId.isEmpty()");
        if (headline.contains("allowPageAnchorRestore()") || headline.contains("coverDockInResults()")) {
            throw new AssertionError("An inline Notes dock must allow new question scrolling");
        }
        require(source, "updateLaneRetry(data);\n        if (revealQuestion) revealCoverQuestion();");
        String snapshot = between(source, "latestQuestion = FollowUpPolicy.originalQuestion(",
                "renderAnswers();");
        before(snapshot, "if (TextUtils.isEmpty(latestQuestion)) {",
                "revealSubmittedQuestion = false;\n            setIfChanged(question, \"\")");
        notesDock(source);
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

    private static void notesDock(String source) {
        String move = between(source, "private boolean updateCoverDockParent(",
                "private static View findDockAccessibilityFocus(");
        require(move, "CoverScreenPolicy.inlineDock(");
        require(move, "coverRetryAboveDock()");
        before(move, "notesSheetVelocity != null", "detach(bottomDock)");
        before(move, "findDockAccessibilityFocus(bottomDock)", "detach(bottomDock)");
        before(move, "parent.addView(bottomDock", "restoreDockAccessibilityFocus(focusTargets)");

        String focus = between(source, "private void restoreDockAccessibilityFocus(",
                "private int summaryCapPx()");
        require(focus, "target.performAccessibilityAction(");
        before(focus, "dockFocusRestorePending = false",
                "resultsScroll.post(MainActivity.this::revealCoverRetry)");

        String touch = between(source, "private View.OnTouchListener notesSheetTouchListener()",
                "private boolean notesVisible()");
        require(touch, "bottomDock.setTranslationY(");
        before(touch, "notesSheetVelocity = null", "updateCoverDockParent(");

        String drag = between(source, "private void startNotesDrag(",
                "private View.DragShadowBuilder notesDragShadow(");
        before(drag, "showCoverNotesDropTarget()", "origin.startDragAndDrop(");
        String drop = between(source, "private View.OnDragListener notesTargetListener()",
                "private void highlightNotesTarget(");
        require(drop, "appendToNotes(text.toString())");
        require(drop, "if (view == coverNotesDropTarget) view.setVisibility(View.INVISIBLE)");
        before(drop, "if (view == coverNotesDropTarget) {",
                "if (!accept) view.setVisibility(View.INVISIBLE);");
        before(drag, "highlightNotesTarget(coverNotesDropTarget, false)",
                "coverNotesDropTarget.setVisibility(View.VISIBLE)");
    }

    private static void before(String source, String first, String second) {
        String compactSource = compact(source);
        String compactFirst = compact(first);
        String compactSecond = compact(second);
        require(compactSource, compactFirst);
        require(compactSource, compactSecond);
        if (compactSource.indexOf(compactFirst) >= compactSource.indexOf(compactSecond)) {
            throw new AssertionError(first + " must precede " + second);
        }
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!compact(source).contains(compact(text))) throw new AssertionError("Missing " + text);
    }

    private static String compact(String source) {
        return source.replaceAll("\\s+", " ");
    }
}
