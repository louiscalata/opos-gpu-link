package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

final class LedgerRetryPolicyTest {
    public static void main(String[] args) throws Exception {
        LaneHealth health = new LaneHealth();
        LaneHealth.Verdict stopped = health.observe("phone", "a", "cancelled", "", 0, "Q", true, 0);
        LaneHealth.Verdict error = health.observe("phone", "b", "failed", "", 0, "Q", true, 0);
        LaneHealth.Verdict garbled = health.observe("phone", "c", "done", "garbled", 5, "Q", true, 0);
        LaneHealth.Verdict working = health.observe("phone", "d", "answering", "", 5, "Q", true, 0);
        LaneHealth.Verdict stuck = health.observe("phone", "d", "answering", "", 5, "Q", true,
                LaneHealth.STALL_ANSWERING_MS);
        LaneHealth.Verdict done = health.observe("phone", "d", "done", "", 5, "Q", true, 30_000);

        DeviceProfile.Kind outer = DeviceProfile.identify(555, 925, 2.25f, 1f,
                DeviceProfile.Posture.CLOSED, null, false).kind;
        for (LaneHealth.Verdict retry : new LaneHealth.Verdict[]{stopped, error, garbled, stuck}) {
            check(LedgerRetryPolicy.show(outer, false, false, true, retry.retryVisible, retry.status == LaneHealth.Status.CANCELLED),
                    "Fold outer offers " + retry.status);
            check(LedgerRetryPolicy.show(DeviceProfile.Kind.FLIP6_COVER, true, false, true,
                    retry.retryVisible, retry.status == LaneHealth.Status.CANCELLED), "Flip cover offers " + retry.status);
        }
        check(!LedgerRetryPolicy.show(outer, false, false, true, working.retryVisible, false),
                "Working lane has no Retry");
        check(!LedgerRetryPolicy.show(outer, false, false, true, done.retryVisible, false),
                "Completed lane has no Retry");
        DeviceProfile.Kind flip = DeviceProfile.Kind.FLIP6_INNER;
        check(LedgerRetryPolicy.show(flip, false, true, true, stopped.retryVisible, true),
                "Flip inner offers Retry on a stopped row even when its card is visible");
        check(LedgerRetryPolicy.show(flip, false, false, true, stopped.retryVisible, true),
                "Flip inner offers Retry on a stopped row with a reachable but hidden card");
        check(!LedgerRetryPolicy.show(flip, false, false, true, false, true),
                "Flip inner keeps an unavailable Retry hidden");
        check(!LedgerRetryPolicy.show(flip, false, true, true, error.retryVisible, false),
                "Flip inner keeps Retry for a failed answer on the visible card");
        DeviceProfile.Kind inner = DeviceProfile.Kind.FOLD8_INNER;
        check(LedgerRetryPolicy.show(inner, false, false, true, stopped.retryVisible, true),
                "Fold inner offers Retry on a stopped row with a reachable but hidden card");
        check(LedgerRetryPolicy.show(inner, false, true, true, stopped.retryVisible, true),
                "Fold inner offers Retry on a stopped row even when its card is open");
        check(!LedgerRetryPolicy.show(inner, false, false, true, false, true),
                "Fold inner keeps an unavailable Retry hidden");
        check(!LedgerRetryPolicy.show(inner, false, false, true, error.retryVisible, false),
                "Fold inner can open the card to retry a failed answer");
        check(LedgerRetryPolicy.show(inner, false, false, false, error.retryVisible, false),
                "Fold inner provides Retry when the row cannot open a card");
        check(LedgerRetryPolicy.show(DeviceProfile.Kind.GENERIC, true, false, true, true, false),
                "Generic cover mode also hides cards");

        float density = 2.25f;
        float gap = 8 * density;
        float contentWidth = 500 * density;
        int minimumWidth = LedgerRetryPolicy.width(contentWidth, 15 * density, gap, density);
        check(minimumWidth >= 48 * density, "Minimum target width");
        int stoppedWidth = LedgerRetryPolicy.width(contentWidth, 42 * density * 1.5f, gap, density);
        check(stoppedWidth >= (42 * 1.5f + 16) * density, "Stopped label fits at 1.5x");
        check(LedgerRetryPolicy.textOffset(stoppedWidth, gap) == stoppedWidth + gap,
                "Row text starts after Retry and a gap");
        int longLabelWidth = LedgerRetryPolicy.width(contentWidth, 190 * density * 1.5f, gap, density);
        check(longLabelWidth < contentWidth / 2, "Long labels leave room for row text");
        check(LedgerRetryPolicy.textOffset(0, gap) == 0, "Other rows keep their text origin");
        checkReaderRetry();
        System.out.println("LedgerRetryPolicyTest: OK");
    }

    private static void checkReaderRetry() throws Exception {
        var strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse("app/src/main/res/values/strings.xml").getElementsByTagName("string");
        Map<String, String> resources = new HashMap<>();
        for (int i = 0; i < strings.getLength(); i++) {
            Element string = (Element) strings.item(i);
            resources.put(string.getAttribute("name"), string.getTextContent());
        }
        Context context = new Context() {
            @Override public String getString(int id) {
                return id == R.string.lane_retry_description
                        ? resources.get("lane_retry_description") : super.getString(id);
            }
        };
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();
            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }
            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        });
        Typography typography = new Typography(context);
        ScoreboardView ledger = new ScoreboardView(context, typography, typography.metrics,
                0xff222222, 0xff008000, 0xffa00000, row -> FrameStatePolicy.resolve(
                        FrameStatePolicy.laneState(row.state), true, false, 0, 0));
        String pane = "phone";
        String label = "↻ Retry";
        NewspaperSummary.Lane stopped = new NewspaperSummary.Lane("Model", "", "Stopped",
                null, null, true, 0, false, null, false, pane);
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(stopped)), true));
        ledger.setRowRetries(Map.of(pane, new ScoreboardView.RowRetry(label, true)));
        View button = ledger.getChildAt(0);
        check("Retry Model with the same question".contentEquals(button.getContentDescription()),
                "Retry announces the bound model");
        NewspaperSummary.Lane other = new NewspaperSummary.Lane("Other", "", "Stopped",
                null, null, true, 0, false, null, false, pane);
        ledger.setRows(ScoreboardLedger.display(ScoreboardLedger.rows(List.of(other)), true));
        check("Retry Other with the same question".contentEquals(button.getContentDescription()),
                "Retry refreshes the model on a reused target");
        View row = ledger.getChildAt(1);
        String[] clicked = {null};
        ledger.setRowRetryListener(target -> clicked[0] = target);

        assertRetryPaint(ledger, label, typography.face(TypeConfig.body().face), 0);
        settings.setReaderMode(true);
        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        typography.useReader(settings);
        assertRetryPaint(ledger, label, context.getResources().getFont(R.font.atkinson_hyperlegible_regular),
                TypeConfig.READER_LABEL_TRACKING);
        check(button.getVisibility() == View.VISIBLE, "Retry is visible with Reader enabled");
        check(button.getWidth() >= 48 && button.getHeight() >= 48, "Retry keeps its touch target");
        check(button.getRight() <= row.getLeft(), "Retry and row targets do not overlap");
        button.performClick();
        check(pane.equals(clicked[0]), "Retry sends the lane key");
        ledger.setRowRetries(Map.of(pane, new ScoreboardView.RowRetry(label, false)));
        clicked[0] = null;
        check(!button.isEnabled(), "Retry mirrors the disabled card action");
        button.performClick();
        check(clicked[0] == null, "Disabled Retry does not dispatch");
    }

    private static void assertRetryPaint(ScoreboardView ledger, String label, Typeface face, float tracking) {
        ledger.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY), 0);
        ledger.layout(0, 0, ledger.getMeasuredWidth(), ledger.getMeasuredHeight());
        boolean[] drawn = {false};
        ledger.onDraw(new Canvas() {
            @Override public void drawText(String text, float x, float y, Paint paint) {
                if (!label.equals(text)) return;
                check(paint.getTypeface() == face, "Retry uses the current ledger typeface");
                check(paint.getLetterSpacing() == tracking, "Retry uses the current label tracking");
                drawn[0] = true;
            }
        });
        check(drawn[0], "Retry label was drawn");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
