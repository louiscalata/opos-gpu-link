package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ScoreboardViewTest {
    public static void main(String[] args) throws Exception {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        android.content.res.Resources resources = new android.content.res.Resources() {
            @Override public android.util.DisplayMetrics getDisplayMetrics() { return metrics; }
            @Override public String getQuantityString(int id, int quantity, Object... args) {
                if (id == R.plurals.answer_comparison_words && quantity == 1) return "1 word";
                return super.getQuantityString(id, quantity, args);
            }
        };
        String fastestBlock = TestStrings.string("ledger_fastest_block").replace("\\n", "\n");
        String mostWordsBlock = TestStrings.string("ledger_longest_block").replace("\\n", "\n");
        String fastestInline = TestStrings.string("ledger_fastest_inline");
        String mostWordsInline = TestStrings.string("ledger_longest_inline");
        String readerMostWords = TestStrings.string("reader_ledger_longest_block");
        String untimedByline = TestStrings.string("answer_comparison_byline_untimed");
        String phoneQueue = TestStrings.string("scoreboard_phone_queue");
        if (!"Most words\\nVerbose · 3 words".equals(
                String.format(readerMostWords, "Verbose", "3 words"))) {
            throw new AssertionError("Wrong reader tile wording");
        }
        Context context = new Context() {
            @Override public android.content.res.Resources getResources() { return resources; }
            @Override public String getString(int id) {
                if (id == R.string.scoreboard_phone_queue) return phoneQueue;
                return id == R.string.stale_snapshot ? "Last received" : super.getString(id);
            }
            @Override public String getString(int id, Object... args) {
                if (id == R.string.answer_comparison_byline) {
                    return String.format("%s · %s · %s", args);
                }
                if (id == R.string.answer_comparison_byline_untimed) {
                    return String.format(untimedByline, args);
                }
                if (id == R.string.ledger_fastest_block) return String.format(fastestBlock, args);
                if (id == R.string.ledger_longest_block) return String.format(mostWordsBlock, args);
                if (id == R.string.ledger_fastest_inline) return String.format(fastestInline, args);
                if (id == R.string.ledger_longest_inline) return String.format(mostWordsInline, args);
                return super.getString(id, args);
            }
        };
        Typography typography = new Typography(context);
        List<String> requests = new ArrayList<>();
        List<ScoreboardLedger.State> frames = new ArrayList<>();
        ScoreboardView ledger = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> {
                    frames.add(row.state);
                    return FrameStatePolicy.resolve(FrameStatePolicy.laneState(row.state),
                            true, false, 0, 0);
                });
        ledger.setRowRetryListener(requests::add);
        ScoreboardView.RowRetry retry = new ScoreboardView.RowRetry("Retry", true);
        ledger.setRowRetries(Map.of("gpu", retry, "phone", retry));
        NewspaperSummary.Lane gpu = lane("GPU model", "Stopped", "gpu");
        NewspaperSummary.Lane phone = lane("Phone model", "Failed: error", "phone");
        show(ledger, gpu, phone);
        View oldRetry = ledger.getChildAt(0);
        View oldRow = ledger.getChildAt(1);
        List<String> reorderedClicks = new ArrayList<>();
        ledger.setRowClickListener(reorderedClicks::add);
        show(ledger, lane("GPU model", "Failed: error", "gpu"),
                lane("Phone model", "Stopped", "phone"));
        oldRetry.performClick();
        oldRow.performClick();
        if (!reorderedClicks.isEmpty()) throw new AssertionError(reorderedClicks);
        ledger.getChildAt(1).performClick();
        if (!reorderedClicks.equals(List.of("phone"))) throw new AssertionError(reorderedClicks);
        if (!requests.isEmpty()) throw new AssertionError("Obsolete Retry dispatched " + requests);
        ledger.getChildAt(0).performClick();
        if (!requests.equals(List.of("phone"))) throw new AssertionError(requests);

        show(ledger, lane("GPU model", "Working", "gpu"));
        ledger.setOffline(true);
        ledger.getChildAt(0).performClick();
        if (!requests.equals(List.of("phone")) || ledger.getChildAt(0).isEnabled()) {
            throw new AssertionError("Offline Retry stayed active");
        }
        if (!ledger.getChildAt(1).getContentDescription().toString().contains("Last received")) {
            throw new AssertionError("Offline row still announced live");
        }
        int width = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        ledger.onMeasure(width, height);
        if (!"Last received".equals(detailText(ledger, 0))) {
            throw new AssertionError("Offline row did not show the last-received label");
        }
        ledger.onDraw(new Canvas());
        if (!frames.isEmpty()) throw new AssertionError("Offline row still drew its live frame");
        ledger.setOffline(false);
        ledger.onMeasure(width, height);
        ledger.onDraw(new Canvas());
        if (!frames.equals(List.of(ScoreboardLedger.State.WORKING))) throw new AssertionError(frames);

        android.animation.ValueAnimator.enabled = true;
        ledger.setReducedMotion(true);
        show(ledger, lane("GPU model", "Working", "gpu"));
        if (ledger.hasAnimationCallback()) throw new AssertionError("Animated initial reduced-motion rows");
        ledger.setReducedMotion(false);
        if (!ledger.hasAnimationCallback()) throw new AssertionError("Motion did not resume");
        ledger.setReducedMotion(true);
        if (ledger.hasAnimationCallback()) throw new AssertionError("Motion kept running");
        android.animation.ValueAnimator.enabled = false;

        View removedRow = ledger.getChildAt(1);
        List<String> clicks = new ArrayList<>();
        ledger.setRowClickListener(clicks::add);
        show(ledger);
        removedRow.performClick();
        show(ledger, phone);
        removedRow.performClick();
        ledger.getChildAt(1).performClick();
        if (!clicks.equals(List.of("phone"))) throw new AssertionError(clicks);
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                new NewspaperSummary.Lane("Quick", "some text", "Done", 1000L, null,
                        true, 2, false, null, false, "gpu"),
                new NewspaperSummary.Lane("Verbose", "more words here", "Done", 2000L, null,
                        true, 3, false, null, false, "phone"))), false));
        ledger.onMeasure(width, height);
        ledger.onLayout(true, 0, 0, 360, 300);
        View fastest = ledger.getChildAt(4);
        View longest = ledger.getChildAt(5);
        if (!"FASTEST\nQuick · 1.0 s".contentEquals(fastest.getContentDescription())
                || !"MOST WORDS\nVerbose · 3 words".contentEquals(longest.getContentDescription())
                || fastest.getHeight() <= 0 || longest.getHeight() <= 0) {
            throw new AssertionError("Missing comparison summary targets");
        }
        List<String> summaryClicks = new ArrayList<>();
        ledger.setRowClickListener(summaryClicks::add);
        fastest.performClick();
        longest.performClick();
        View lastRow = ledger.getChildAt(3);
        if (!summaryClicks.isEmpty() || fastest.isClickable() || longest.isClickable()
                || fastest.isFocusable() || longest.isFocusable()
                || fastest.getTop() != lastRow.getBottom() + 8
                || fastest.getBottom() != ledger.getMeasuredHeight()) {
            throw new AssertionError("Default summaries became actions or changed geometry");
        }
        String buttonRole = lastRow.getAccessibilityClassName().toString();
        if (buttonRole.contentEquals(fastest.getAccessibilityClassName())
                || buttonRole.contentEquals(longest.getAccessibilityClassName())) {
            throw new AssertionError("Non-actionable comparison tiles have the row button role");
        }

        ledger.setCompact(true);
        ledger.onMeasure(width, height);
        ledger.onLayout(true, 0, 0, 360, ledger.getMeasuredHeight());
        if (!"FASTEST\nQuick · 1.0 s".contentEquals(fastest.getContentDescription())
                || fastest.getTop() != lastRow.getBottom() + 8) {
            throw new AssertionError("Default summaries used compact look geometry");
        }

        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.onMeasure(width, height);
        ledger.onLayout(true, 0, 0, 360, ledger.getMeasuredHeight());
        fastest.performClick();
        longest.performClick();
        String compactFastest = fastest.getContentDescription().toString();
        String compactMostWords = longest.getContentDescription().toString();
        if (!compactFastest.startsWith("FASTEST") || !compactFastest.endsWith(" · 1.0 s")
                || !compactMostWords.startsWith("MOST WORDS")
                || !compactMostWords.endsWith(" · 3 words")
                || ledger.getChildAt(1).getMeasuredHeight() < 48
                || fastest.getHeight() < 48 || longest.getHeight() < 48
                || !fastest.isClickable() || !longest.isClickable()
                || !fastest.isFocusable() || !longest.isFocusable()
                || !summaryClicks.equals(List.of("gpu", "phone"))) {
            throw new AssertionError("Compact scoreboard did not preserve touch targets");
        }
        if (!buttonRole.contentEquals(fastest.getAccessibilityClassName())
                || !buttonRole.contentEquals(longest.getAccessibilityClassName())) {
            throw new AssertionError("Actionable comparison tiles need the same button role as rows");
        }

        show(ledger, lane("Nemotron Mini 4B", WorkingIndicator.STREAMING, "phone", null, 0));
        ledger.onMeasure(width, height);
        if (!"phone · Working".equals(detailText(ledger, 0))) {
            throw new AssertionError("Wrong working row metadata: " + detailText(ledger, 0));
        }
        String workingDescription = ledger.getChildAt(1).getContentDescription().toString();
        if (!workingDescription.contains("phone, working") || workingDescription.contains("Not measured")) {
            throw new AssertionError("Wrong working row description: " + workingDescription);
        }
        show(ledger, lane("Nemotron Mini 4B", WorkingIndicator.STREAMING, "phone", null, 1));
        ledger.onMeasure(width, height);
        if (!"phone · Working · 1 word".equals(detailText(ledger, 0))) {
            throw new AssertionError("Wrong untimed streaming metadata: " + detailText(ledger, 0));
        }
        String streamingDescription = ledger.getChildAt(1).getContentDescription().toString();
        if (!streamingDescription.endsWith(", phone, working, 1 word")) {
            throw new AssertionError("Wrong untimed streaming description: " + streamingDescription);
        }
        show(ledger, lane("Nemotron Mini 4B", WorkingIndicator.STREAMING, "phone", 1200L, 2));
        ledger.onMeasure(width, height);
        if (!"phone · Working · 1.2 s · 2 words".equals(detailText(ledger, 0))) {
            throw new AssertionError("Wrong timed streaming metadata: " + detailText(ledger, 0));
        }
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("Empty", "Done", "phone", null, 0),
                lane("Failed", "Failed: error", "phone", null, 0)), true), true));
        ledger.onMeasure(width, height);
        if (!"phone · Not measured · 0 words".equals(detailText(ledger, 0))
                || !"phone · Failed · Not measured · 0 words".equals(detailText(ledger, 1))) {
            throw new AssertionError("Wrong done or failed metadata: "
                    + detailText(ledger, 0) + " / " + detailText(ledger, 1));
        }

        checkRowDetails(ledger, width, height, "Queued", null, 0, "phone · Queued");
        checkRowDetails(ledger, width, height, "Paused", null, 0, "phone · Paused");
        checkRowDetails(ledger, width, height, "Loading model", null, 0,
                "phone · Preparing model");
        checkRowDetails(ledger, width, height, "Stopped", null, 0, "phone · Stopped");
        checkRowDetails(ledger, width, height, "Queued", 3200L, 123,
                "phone · Queued · 3.2 s · 123 words");
        checkRowDetails(ledger, width, height, "Paused", 3200L, 123,
                "phone · Paused · 3.2 s · 123 words");
        checkRowDetails(ledger, width, height, "Loading model", 3200L, 123,
                "phone · Preparing model · 3.2 s · 123 words");
        checkRowDetails(ledger, width, height, "Stopped", 3200L, 123,
                "phone · Stopped · 3.2 s · 123 words");

        ledger.setCompact(false);
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("A", "Done", "gpu", 1000L, 4),
                lane("B", "Done", "phone", 2000L, 8))), false));
        ledger.onMeasure(width, height);
        ledger.onLayout(true, 0, 0, 360, ledger.getMeasuredHeight());
        if (fastest.getHeight() < 48 || longest.getHeight() < 48
                || !fastest.isClickable() || !longest.isClickable()) {
            throw new AssertionError("Two-column active-look summaries need 48dp targets: "
                    + fastest.getHeight() + " / " + longest.getHeight());
        }

        ledger.setCompact(true);
        metrics.scaledDensity = 1.5f;
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("Granite 4.1 3B Instruct Long", "Done", "gpu", 1000L, 4),
                lane("Ace", "Done", "phone", 2000L, 8))), false));
        ledger.onMeasure(width, height);
        String longFastest = summaryText(ledger, "fastestLayout");
        String longMostWords = summaryText(ledger, "longestLayout");
        if (!longFastest.startsWith("FASTEST\n") || !longFastest.endsWith(" · 1.0 s")
                || longFastest.contains("Granite 4.1 3B")
                || !longMostWords.endsWith(" · 8 words")
                || !fastest.getContentDescription().toString()
                        .contains("Granite 4.1 3B")) {
            throw new AssertionError("Compact summary clipped a metric: " + longFastest
                    + " / " + longMostWords + " / " + fastest.getContentDescription());
        }

        metrics.scaledDensity = 1f;
        ledger.setCompact(false);
        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("Granite", "Done", "gpu", 1000L, 4),
                lane("Ace", "Done", "phone", 2000L, 8),
                lane("Nemotron", "Done", "m1", 3000L, 12),
                lane("Qwen", "Done", "m2", 4000L, 16))), false));
        DesignTokens.active = null;
        ledger.onMeasure(width, height);
        int originalHeightWithoutGaps = ledger.getMeasuredHeight();
        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.setCompact(true);
        ledger.onMeasure(width, height);
        if (ledger.getMeasuredHeight() > originalHeightWithoutGaps) {
            throw new AssertionError("Compact scoreboard exceeded original height");
        }

        DesignTokens.active = null;
        ledger.setCompact(false);
        show(ledger, gpu, phone);
        ledger.onMeasure(width, height);
        int touchingHeight = ledger.getMeasuredHeight();
        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.onMeasure(width, height);
        if (ledger.getMeasuredHeight() != touchingHeight + 8) {
            throw new AssertionError("Active-look scoreboard rows need an 8dp gap");
        }

        show(ledger, lane("Active phone", "Working", "phone"),
                lane("Queued computer", "Queued", "gpu"),
                lane("Queued phone", "Queued", "m1"));
        ledger.setPhoneLaneQueued(true);
        ledger.onMeasure(width, height);
        View queuedPhone = ledger.getChildAt(5);
        if (!phoneQueue.equals(summaryText(ledger, "waitingLayout"))
                || !queuedPhone.getContentDescription().toString().endsWith(", " + phoneQueue)
                || ledger.getChildAt(1).getContentDescription().toString().contains(phoneQueue)
                || ledger.getChildAt(3).getContentDescription().toString().contains(phoneQueue)) {
            throw new AssertionError("Phone queue footer must be announced only on the queued phone row");
        }
        ledger.setOffline(true);
        if (queuedPhone.getContentDescription().toString().contains(phoneQueue)) {
            throw new AssertionError("Offline row announced the hidden phone queue footer");
        }
        ledger.setOffline(false);
        ledger.setPhoneLaneQueued(false);
        if (queuedPhone.getContentDescription().toString().contains(phoneQueue)) {
            throw new AssertionError("Row announced the phone queue footer after it was hidden");
        }

        DesignTokens.active = null;
        show(ledger);
        ledger.onMeasure(width, height);
        if (fastest.getVisibility() != View.GONE || longest.getVisibility() != View.GONE) {
            throw new AssertionError("Obsolete comparison summary targets");
        }
        ledger.onLayout(true, 0, 0, 360, 100);
        ledger.onDraw(new Canvas());
        System.out.println("ScoreboardViewTest: OK");
    }

    private static void checkRowDetails(ScoreboardView view, int width, int height, String state,
                                        Long elapsed, int words, String expected) throws Exception {
        show(view, lane("Nemotron Mini 4B", state, "phone", elapsed, words));
        view.onMeasure(width, height);
        String actual = detailText(view, 0);
        if (!expected.equals(actual)) {
            throw new AssertionError("Wrong row metadata for " + state + ": expected "
                    + expected + ", got " + actual);
        }
    }

    private static void show(ScoreboardView view, NewspaperSummary.Lane... lanes) {
        view.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(lanes)), true));
    }

    private static NewspaperSummary.Lane lane(String name, String state, String pane) {
        return new NewspaperSummary.Lane(name, "answer", state, null, null,
                true, 1, "Working".equals(state), null, false, pane);
    }

    private static NewspaperSummary.Lane lane(String name, String state, String pane,
                                               Long elapsed, int words) {
        return new NewspaperSummary.Lane(name, "answer", state, elapsed, elapsed,
                true, words, false, null, false, pane);
    }

    private static String summaryText(ScoreboardView view, String fieldName) throws Exception {
        java.lang.reflect.Field field = ScoreboardView.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return ((android.text.StaticLayout) field.get(view)).getText().toString();
    }

    private static String detailText(ScoreboardView view, int row) throws Exception {
        java.lang.reflect.Field field = ScoreboardView.class.getDeclaredField("details");
        field.setAccessible(true);
        return ((android.text.StaticLayout[]) field.get(view))[row].getText().toString();
    }
}
