package os.opos.launcher;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FlipLedgerViewsTest {
    public static void main(String[] args) {
        Context context = new Context();
        context.getResources().getDisplayMetrics().scaledDensity = 1.5f;
        TextView body = new TextView(context);
        body.setText("A long answer with many words across many rendered lines");
        body.setTextSize(16);
        FlipLedgerViews.coverBody(body);
        if (body.getMaxLines() != 3 || body.getEllipsize() != TextUtils.TruncateAt.END) {
            throw new AssertionError("Cover body exceeded its line budget");
        }
        String fitted = FlipLedgerViews.fitCoverBody(body,
                "First complete second complete third complete fourth complete", 60);
        if (!fitted.endsWith("…") || fitted.endsWith("com…")
                || android.text.StaticLayout.Builder.obtain(fitted, 0, fitted.length(),
                        body.getPaint(), 60).build().getLineCount() > 3) {
            throw new AssertionError("Cover body cut through a word or exceeded three lines: " + fitted);
        }
        TextView phone = new TextView(context);
        FlipLedgerPageBuilder.innerHeading(phone, "Phone · Galaxy Z Flip6", true);
        if (phone.getVisibility() != View.VISIBLE || !phone.isAccessibilityHeading()
                || !phone.getText().toString().startsWith("Phone")) {
            throw new AssertionError("Inner Phone heading missing");
        }
        TextView computer = new TextView(context);
        FlipLedgerPageBuilder.innerHeading(computer, "Computer · MacBook", true);
        if (computer.getVisibility() != View.VISIBLE || !computer.isAccessibilityHeading()
                || !computer.getText().toString().startsWith("Computer")) {
            throw new AssertionError("Inner Computer heading missing");
        }
        FlipLedgerPageBuilder.innerHeading(phone, "Phone", false);
        if (phone.getVisibility() != View.GONE) throw new AssertionError("Fold heading changed");
        TextView label = new TextView(context);
        TextView coverBody = new TextView(context);
        LinearLayout panel = FlipLedgerPageBuilder.coverPanel(context, label, coverBody, null, 1);
        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> null);
        LinearLayout content = new LinearLayout(context);
        View question = new View(context);
        content.addView(question);
        FlipLedgerPageBuilder.attachCover(content, question, panel, scoreboard, 1);
        if (content.getChildAt(1) != panel || content.getChildAt(2) != scoreboard
                || panel.getChildAt(0) != label || panel.getChildAt(1) != coverBody
                || !label.isAccessibilityHeading()) {
            throw new AssertionError("Cover assembly lost its visible panel or scoreboard");
        }
        TextView askLabel = new TextView(context);
        FlipLedgerPolicy.CoverBudget budget = FlipLedgerPolicy.coverBudget(360, 1f);
        FlipLedgerPageBuilder.applyCoverBudget(askLabel, coverBody, scoreboard, budget);
        if (coverBody.getMaxLines() != budget.bodyLines()
                || scoreboard.getVisibility() != View.VISIBLE) {
            throw new AssertionError("Cover budget was not applied to built views");
        }
        Button send = new Button(context);
        Button stop = new Button(context);
        Button ask = new Button(context);
        send.setText("Send");
        stop.setText("Stop");
        ask.setText("Ask");
        FlipLedgerPageBuilder.coverActions(send, stop, ask, 84, 52, 48);
        for (Button action : new Button[]{send, stop, ask}) {
            action.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST));
            if (action.getMeasuredWidth() < 84 || action.getMeasuredHeight() < 52
                    || action.getText().length() == 0) {
                throw new AssertionError(action.getText() + " target is too small");
            }
        }
        System.out.println("FlipLedgerViewsTest: OK");
    }
}
