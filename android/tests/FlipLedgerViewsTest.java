package os.opos.launcher;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Map;
import android.content.SharedPreferences;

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
        LinearLayout innerAnswers = new LinearLayout(context);
        LinearLayout phoneCard = new LinearLayout(context);
        phoneCard.addView(phone);
        innerAnswers.addView(phoneCard);
        FlipLedgerPageBuilder.updateInnerPage(List.of(new FlipLedgerPageBuilder.InnerAnswer(
                phoneCard, phone, "Phone · Galaxy Z Flip6", true)), true);
        if (phone.getVisibility() != View.VISIBLE || !phone.isAccessibilityHeading()
                || !phone.getText().toString().startsWith("Phone")) {
            throw new AssertionError("Inner Phone heading missing");
        }
        TextView computer = new TextView(context);
        LinearLayout computerCard = new LinearLayout(context);
        computerCard.addView(computer);
        innerAnswers.addView(computerCard);
        FlipLedgerPageBuilder.updateInnerPage(List.of(
                new FlipLedgerPageBuilder.InnerAnswer(phoneCard, phone,
                        "Phone · Galaxy Z Flip6", true),
                new FlipLedgerPageBuilder.InnerAnswer(computerCard, computer,
                        "Computer · MacBook", true)), true);
        if (computer.getVisibility() != View.VISIBLE || !computer.isAccessibilityHeading()
                || !computer.getText().toString().startsWith("Computer")) {
            throw new AssertionError("Inner Computer heading missing");
        }
        FlipLedgerPageBuilder.updateInnerPage(List.of(new FlipLedgerPageBuilder.InnerAnswer(
                phoneCard, phone, "Phone", true)), false);
        if (phone.getVisibility() != View.GONE) throw new AssertionError("Fold heading changed");
        TextView label = new TextView(context);
        TextView coverBody = new TextView(context);
        Button panelRetry = new Button(context);
        panelRetry.setText("Retry");
        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> null);
        LinearLayout content = new LinearLayout(context);
        View question = new View(context);
        content.addView(question);
        LinearLayout panel = FlipLedgerPageBuilder.buildCoverPage(context, content, question,
                label, coverBody, panelRetry, scoreboard, null, 1);
        if (content.getChildAt(1) != panel || content.getChildAt(2) != scoreboard
                || panel.getChildAt(0) != label || panel.getChildAt(1) != coverBody
                || panel.getChildAt(2) != panelRetry
                || !label.isAccessibilityHeading()) {
            throw new AssertionError("Cover assembly lost its visible panel or scoreboard");
        }
        TextView askLabel = new TextView(context);
        FlipLedgerPolicy.CoverBudget budget = FlipLedgerPolicy.coverBudget(360, 1f);
        FlipLedgerPageBuilder.applyCoverBudget(askLabel, coverBody, scoreboard, budget);
        if (coverBody.getMaxLines() != budget.bodyLines()
                || askLabel.getVisibility() != (budget.askLabel() ? View.VISIBLE : View.GONE)) {
            throw new AssertionError("Cover budget was not applied to built views");
        }
        Button send = new Button(context);
        Button stop = new Button(context);
        Button ask = new Button(context);
        send.setText("Send");
        stop.setText("Stop");
        ask.setText("Reset");
        FlipLedgerPageBuilder.coverActions(send, stop, ask, 84, 52, 48);
        for (Button action : new Button[]{send, stop, ask}) {
            action.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST));
            if (action.getMeasuredWidth() < 84 || action.getMeasuredHeight() < 52
                    || action.getText().length() == 0) {
                throw new AssertionError(action.getText() + " target is too small");
            }
        }
        if (!"Reset".contentEquals(ask.getText())) throw new AssertionError("Reset label missing");
        measuredPage(context, panel, panelRetry, coverBody, scoreboard);
        System.out.println("FlipLedgerViewsTest: OK");
    }

    private static void measuredPage(Context context, LinearLayout panel, Button panelRetry,
                                     TextView body, ScoreboardView scoreboard) {
        DesignTokens.active = DesignTokens.OPTION_C;
        for (float scale : new float[]{1f, 1.5f}) {
            context.getResources().getDisplayMetrics().scaledDensity = scale;
            body.setTextSize(16);
            ((TextView) panel.getChildAt(0)).setTextSize(12);
            panelRetry.setTextSize(16);
            TextView budgetAskLabel = new TextView(context);
            budgetAskLabel.setText("Ask a question");
            budgetAskLabel.setTextSize(12);
            TextView masthead = new TextView(context);
            masthead.setText("OPOS GPU Link · Answering");
            masthead.setTextSize(20);
            masthead.setMinimumHeight(40);
            LinearLayout composer = new LinearLayout(context);
            composer.addView(budgetAskLabel);
            TextView prompt = new TextView(context);
            prompt.setText("Question");
            prompt.setTextSize(16);
            composer.addView(prompt);
            Button sendAction = new Button(context);
            sendAction.setText("Send");
            sendAction.setTextSize(16);
            FlipLedgerPageBuilder.coverActions(sendAction, new Button(context),
                    new Button(context), 84, 52, 48);
            composer.addView(sendAction);
            View thumbBar = new View(context);
            thumbBar.setMinimumHeight(48);
            ScoreboardLedger.Row failed = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("An extraordinarily long model name that wraps",
                            "", "Failed", null, null, true, 0, false, null, false, "gpu")),
                    true).get(0);
            ScoreboardLedger.Row working = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("An extraordinarily long model name that wraps",
                            "", "Working", null, null, true, 0, false, null, false, "gpu")),
                    true).get(0);
            Button laneRetry = new Button(context);
            laneRetry.setText("Retry");
            final boolean[] tapped = {false};
            for (boolean retryVisible : new boolean[]{false, true}) {
                ScoreboardLedger.Row row = retryVisible ? failed : working;
                FlipLedgerPageBuilder.updateCoverRetry(panelRetry, row, laneRetry, false,
                        view -> tapped[0] = true);
                scoreboard.setRowRetries(retryVisible ? Map.of(row.pane,
                        new ScoreboardView.RowRetry("Retry this model", true)) : Map.of());
                FlipLedgerPolicy.CoverBudget fitted = FlipLedgerPageBuilder.measuredCoverBudget(
                        masthead, composer, thumbBar, budgetAskLabel, panel, body, scoreboard,
                        List.of(row), "A long status with complete words across the panel",
                        374, 360, 1);
                LinearLayout page = new LinearLayout(context);
                page.setPadding(0, Space.S, 0, 0);
                page.addView(masthead);
                page.addView(composer);
                page.addView(thumbBar);
                page.addView((LinearLayout) panel.getParent());
                page.measure(View.MeasureSpec.makeMeasureSpec(374, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                if (fitted.stackDp() > 360 || page.getMeasuredHeight() > 360
                        || page.getMeasuredHeight() != fitted.stackDp()
                        || scoreboard.getChildCount() != 2 + 2 * fitted.scoreboardRows()
                        || budgetAskLabel.getVisibility() != (fitted.askLabel() ? View.VISIBLE : View.GONE)
                        || panelRetry.getVisibility() != (retryVisible ? View.VISIBLE : View.GONE)
                        || retryVisible && panelRetry.getMeasuredHeight() < 48) {
                    throw new AssertionError("Cover stack clipped at font scale " + scale
                            + " with Retry " + retryVisible + ": " + fitted
                            + ", measured " + page.getMeasuredHeight());
                }
                if (retryVisible && (!panelRetry.isEnabled() || !panelRetry.performClick()
                        || !tapped[0])) {
                    throw new AssertionError("Failed lane lost its cover Retry");
                }
                page.removeAllViews();
            }
            LayoutPreference preference = new LayoutPreference(new SharedPreferences() {
                private String value = LayoutChoice.FRONT_PAGE.id;
                public String getString(String key, String fallback) { return value; }
                public Editor edit() { return new Editor() {
                    public Editor putString(String key, String next) { value = next; return this; }
                    public void apply() {}
                }; }
            });
            View bus = new View(context);
            DisplayLayoutSlot slot = new DisplayLayoutSlot(preference, scoreboard, bus);
            for (LayoutChoice choice : new LayoutChoice[]{LayoutChoice.BUS, LayoutChoice.MIXED}) {
                slot.select(choice);
                FlipLedgerPageBuilder.measuredCoverBudget(masthead, composer, thumbBar,
                        budgetAskLabel, panel, body, scoreboard, List.of(failed), "Status", 374, 360, 1);
                if (scoreboard.getVisibility() != View.GONE || bus.getVisibility() != View.VISIBLE) {
                    throw new AssertionError("Cover update overrode display layout");
                }
            }
            slot.select(LayoutChoice.FRONT_PAGE);
            if (scoreboard.getVisibility() != View.VISIBLE) {
                throw new AssertionError("Front Page did not show the scoreboard");
            }
            ScoreboardLedger.Row stopped = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("Stopped model", "", "Stopped", null, null,
                            true, 0, false, null, false, "phone")), true).get(0);
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, false,
                    view -> tapped[0] = true);
            if (panelRetry.getVisibility() != View.VISIBLE || !panelRetry.isEnabled()) {
                throw new AssertionError("Stopped lane lost its cover Retry");
            }
        }
        DesignTokens.active = null;
    }
}
