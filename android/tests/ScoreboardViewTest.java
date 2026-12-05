package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ScoreboardViewTest {
    public static void main(String[] args) throws Exception {
        String fastestBlock = TestStrings.string("ledger_fastest_block").replace("\\n", "\n");
        String mostWordsBlock = TestStrings.string("ledger_longest_block").replace("\\n", "\n");
        String fastestInline = TestStrings.string("ledger_fastest_inline");
        String mostWordsInline = TestStrings.string("ledger_longest_inline");
        String readerMostWords = TestStrings.string("reader_ledger_longest_block");
        if (!"Most words\\nVerbose · 3 words".equals(
                String.format(readerMostWords, "Verbose", "3 words"))) {
            throw new AssertionError("Wrong reader tile wording");
        }
        Context context = new Context() {
            @Override public String getString(int id) {
                return id == R.string.stale_snapshot ? "Last received" : super.getString(id);
            }
            @Override public String getString(int id, Object... args) {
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
        ledger.setCompact(true);
        ledger.onMeasure(width, height);
        ledger.onLayout(true, 0, 0, 360, ledger.getMeasuredHeight());
        List<String> summaryClicks = new ArrayList<>();
        ledger.setRowClickListener(summaryClicks::add);
        fastest.performClick();
        longest.performClick();
        if (!"FASTEST · Quick · 1.0 s".contentEquals(fastest.getContentDescription())
                || !"MOST WORDS · Verbose · 3 words".contentEquals(longest.getContentDescription())
                || ledger.getChildAt(1).getMeasuredHeight() < 48
                || fastest.getHeight() < 48 || longest.getHeight() < 48
                || !summaryClicks.equals(List.of("gpu", "phone"))) {
            throw new AssertionError("Compact scoreboard did not preserve touch targets");
        }

        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.setCompact(false);
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("Granite reasoning model", "Done", "gpu", 1000L, 4),
                lane("Ace instruct model", "Done", "phone", 2000L, 8),
                lane("Nemotron compact model", "Done", "m1", 3000L, 12),
                lane("Qwen response model", "Done", "m2", 4000L, 16))), false));
        ledger.onMeasure(width, height);
        int fourRowFullHeight = ledger.getMeasuredHeight();
        ledger.setCompact(true);
        ledger.onMeasure(width, height);
        if (ledger.getMeasuredHeight() >= fourRowFullHeight) {
            throw new AssertionError("Compact four-row scoreboard was not shorter");
        }

        DesignTokens.active = null;
        show(ledger, gpu, phone);
        ledger.onMeasure(width, height);
        int touchingHeight = ledger.getMeasuredHeight();
        DesignTokens.active = DesignTokens.OPTION_C;
        ledger.onMeasure(width, height);
        if (ledger.getMeasuredHeight() != touchingHeight + 8) {
            throw new AssertionError("Active-look scoreboard rows need an 8dp gap");
        }
        DesignTokens.active = null;
        show(ledger);
        ledger.onMeasure(width, height);
        if (fastest.getVisibility() != View.GONE || longest.getVisibility() != View.GONE) {
            throw new AssertionError("Obsolete comparison summary targets");
        }
        ledger.onLayout(true, 0, 0, 360, 100);
        ledger.onDraw(new Canvas());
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
}
