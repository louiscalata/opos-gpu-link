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
        phone.setVisibility(View.GONE);
        LinearLayout innerAnswers = new LinearLayout(context);
        LinearLayout phoneCard = new LinearLayout(context);
        phoneCard.addView(phone);
        TextView phoneModel = new TextView(context);
        phoneCard.addView(phoneModel);
        LinearLayout phoneTitleRow = FlipLedgerPageBuilder.innerTitleRow(
                context, phoneCard, phoneModel);
        if (phoneCard.getChildAt(1) != phoneTitleRow
                || phoneTitleRow.getChildAt(0) != phoneModel) {
            throw new AssertionError("Phone card assembly changed");
        }
        innerAnswers.addView(phoneCard);
        FlipLedgerPageBuilder.updateInnerPage(List.of(new FlipLedgerPageBuilder.InnerAnswer(
                phoneCard, phone, "Phone · Galaxy Z Flip6", true)), true);
        if (phone.getVisibility() != View.VISIBLE || !phone.isAccessibilityHeading()
                || !phone.getText().toString().startsWith("Phone")) {
            throw new AssertionError("Inner Phone heading missing");
        }
        TextView computer = new TextView(context);
        computer.setVisibility(View.GONE);
        LinearLayout computerCard = new LinearLayout(context);
        computerCard.addView(computer);
        TextView computerModel = new TextView(context);
        computerCard.addView(computerModel);
        LinearLayout computerTitleRow = FlipLedgerPageBuilder.innerTitleRow(
                context, computerCard, computerModel);
        if (computerCard.getChildAt(1) != computerTitleRow
                || computerTitleRow.getChildAt(0) != computerModel) {
            throw new AssertionError("Computer card assembly changed");
        }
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
        phone.setVisibility(View.GONE);
        computer.setVisibility(View.GONE);
        FlipLedgerPageBuilder.updateInnerPage(List.of(
                new FlipLedgerPageBuilder.InnerAnswer(phoneCard, phone,
                        "Phone · Galaxy Z Flip6", true),
                new FlipLedgerPageBuilder.InnerAnswer(computerCard, computer,
                        "Computer · MacBook", true)), true);
        if (phone.getVisibility() != View.VISIBLE || computer.getVisibility() != View.VISIBLE) {
            throw new AssertionError("Inner headings stayed hidden after a page update");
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
        Button send = new Button(context);
        Button stop = new Button(context);
        Button ask = new Button(context);
        send.setText("Send");
        stop.setText("Stop");
        ask.setText("Reset");
        int actionWidth = FlipLedgerPageBuilder.COVER_ACTION_WIDTH_DP;
        int actionHeight = CoverScreenPolicy.composerRowDp(false);
        int actionFloor = CoverScreenPolicy.MIN_ACTION_ROW_DP;
        FlipLedgerPageBuilder.coverActions(send, stop, ask,
                actionWidth, actionHeight, actionFloor);
        for (Button action : new Button[]{send, stop, ask}) {
            action.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST));
            if (action.getMeasuredWidth() < actionWidth
                    || action.getMeasuredHeight() < actionHeight
                    || action.getText().length() == 0) {
                throw new AssertionError(action.getText() + " target is too small");
            }
        }
        if (!"Reset".contentEquals(ask.getText())) throw new AssertionError("Reset label missing");
        measuredPage();
        dockedCoverPage();
        System.out.println("FlipLedgerViewsTest: OK");
    }

    private static void dockedCoverPage() {
        Context context = new Context();
        context.getResources().getDisplayMetrics().density = 2f;
        DesignTokens.active = DesignTokens.OPTION_C;
        for (float scale : new float[]{1f, 1.5f}) {
            context.getResources().getDisplayMetrics().scaledDensity = 2f * scale;
            TextView masthead = new TextView(context);
            masthead.setText("GPU Link · Streaming");
            masthead.setMinimumHeight(80);
            TextView label = new TextView(context);
            label.setText("STATUS");
            label.setTextSize(12);
            TextView body = new TextView(context);
            body.setTextSize(16);
            Button retry = new Button(context);
            Typography typography = new Typography(context);
            ScoreboardView scoreboard = new ScoreboardView(context, typography,
                    typography.metrics, 0, 0, 0, row -> null);
            LinearLayout results = new LinearLayout(context);
            results.setPadding(24, 8, 24, 16);
            View question = new View(context);
            question.setVisibility(View.GONE);
            results.addView(question);
            LinearLayout panel = FlipLedgerPageBuilder.buildCoverPage(context, results,
                    question, label, body, retry, scoreboard, null, 2f);
            LinearLayout composer = new LinearLayout(context);
            composer.setMinimumHeight(192);
            View tabs = new View(context);
            tabs.setMinimumHeight(96);
            ScoreboardLedger.Row second = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("Nemotron 3.5 Bolt", "", "Done",
                            100L, 8L, true, 0, false, null, false, "gpu")), true).get(0);
            int frameHeight = 720;
            int resultsTop = 208;
            int dockHeight = 192 + 96;
            int composerTop = frameHeight - dockHeight;
            int viewport = composerTop - resultsTop;
            FlipLedgerPolicy.CoverBudget budget = FlipLedgerPageBuilder.measuredCoverBudget(
                    masthead, composer, tabs, null, results, panel, body, scoreboard,
                    scoreboard, List.of(second), "Nemotron Mini 4B · Working", 748,
                    FlipLedgerPageBuilder.contentWidth(results, 748), frameHeight,
                    viewport, dockHeight, 2f);
            results.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            results.layout(0, resultsTop, 748, resultsTop + results.getMeasuredHeight());
            composer.layout(0, composerTop, 748, composerTop + 192);
            tabs.layout(0, composer.getBottom(), 748, frameHeight);
            if (panel.getVisibility() != View.VISIBLE || budget.scoreboardRows() != 0
                    || scoreboard.getVisibility() == View.VISIBLE
                    && results.getBottom() > composer.getTop()) {
                throw new AssertionError("Docked cover row intersects composer at font scale "
                        + scale + ": " + budget);
            }
            ScoreboardLedger.Row failed = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("Nemotron Mini 4B", "", "Failed",
                            null, null, true, 0, false, null, false, "gpu")), true).get(0);
            Button laneRetry = new Button(context);
            laneRetry.setText("Retry");
            FlipLedgerPageBuilder.updateCoverRetry(retry, failed, laneRetry, false, view -> {});
            String failedBody = "The model stopped before the answer was complete";
            body.setText(failedBody);
            body.setMaxLines(1);
            body.setVisibility(View.VISIBLE);
            results.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int withBody = results.getMeasuredHeight();
            body.setVisibility(View.GONE);
            results.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int withoutBody = results.getMeasuredHeight();
            body.setVisibility(View.VISIBLE);
            int retryResultsTop = 184;
            int retryViewport = composerTop - retryResultsTop;
            if (withBody <= retryViewport || withoutBody > retryViewport
                    || withBody + 2 * Space.S + 80 + dockHeight > frameHeight) {
                throw new AssertionError("Retry cover did not exercise the dock-only overflow at "
                        + scale + ": " + withBody + "/" + withoutBody);
            }
            FlipLedgerPolicy.CoverBudget retryBudget = FlipLedgerPageBuilder.measuredCoverBudget(
                    masthead, composer, tabs, null, results, panel, body, scoreboard,
                    scoreboard, List.of(failed), failedBody, 748,
                    FlipLedgerPageBuilder.contentWidth(results, 748), frameHeight,
                    retryViewport, dockHeight, 2f);
            results.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            results.layout(0, retryResultsTop, 748, retryResultsTop + results.getMeasuredHeight());
            if (panel.getVisibility() != View.VISIBLE || label.getVisibility() != View.VISIBLE
                    || retry.getVisibility() != View.VISIBLE || !retry.isEnabled()
                    || body.getVisibility() != View.GONE || retryBudget.bodyLines() != 0
                    || scoreboard.getVisibility() != View.GONE
                    || results.getBottom() > composer.getTop()) {
                throw new AssertionError("Docked cover lost Retry or crossed the composer at "
                        + scale + ": " + retryBudget + ", bottom " + results.getBottom());
            }
            scoreboard.setRows(ScoreboardLedger.display(List.of(second), true));
            scoreboard.setVisibility(View.VISIBLE);
            results.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            results.layout(0, resultsTop, 748, resultsTop + results.getMeasuredHeight());
            if (results.getBottom() <= composer.getTop()
                    || !FlipLedgerPageBuilder.hideOverflowingSurface(results, scoreboard,
                            viewport)
                    || scoreboard.getVisibility() != View.GONE) {
                throw new AssertionError("Post-layout cover overflow stayed visible at " + scale);
            }
            DesignTokens.active = null;
            scoreboard.setVisibility(View.VISIBLE);
            if (FlipLedgerPageBuilder.hideOverflowingSurface(results, scoreboard, viewport)
                    || scoreboard.getVisibility() != View.VISIBLE) {
                throw new AssertionError("Default cover changed its scoreboard visibility");
            }
            DesignTokens.active = DesignTokens.OPTION_C;
        }
        DesignTokens.active = null;
    }

    private static void measuredPage() {
        DesignTokens.active = DesignTokens.OPTION_C;
        Context context = new Context();
        context.getResources().getDisplayMetrics().density = 2f;
        TextView label = new TextView(context);
        TextView body = new TextView(context);
        Button panelRetry = new Button(context);
        panelRetry.setText("Retry");
        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> null);
        LinearLayout content = new LinearLayout(context);
        View question = new View(context);
        content.addView(question);
        LinearLayout panel = FlipLedgerPageBuilder.buildCoverPage(context, content, question,
                label, body, panelRetry, scoreboard, null, 2);
        content.setPadding(24, 8, 24, 16);
        LinearLayout.LayoutParams panelParams = (LinearLayout.LayoutParams) panel.getLayoutParams();
        panelParams.leftMargin = 8;
        panelParams.rightMargin = 8;
        panel.setLayoutParams(panelParams);
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        contentParams.leftMargin = 12;
        contentParams.rightMargin = 12;
        content.setLayoutParams(contentParams);
        for (float scale : new float[]{1f, 1.5f}) {
            context.getResources().getDisplayMetrics().scaledDensity = 2 * scale;
            body.setTextSize(16);
            ((TextView) panel.getChildAt(0)).setTextSize(12);
            panelRetry.setTextSize(16);
            TextView budgetAskLabel = new TextView(context);
            budgetAskLabel.setText("Ask a question");
            budgetAskLabel.setTextSize(12);
            TextView masthead = new TextView(context);
            masthead.setText("OPOS GPU Link · Answering");
            masthead.setTextSize(20);
            masthead.setMinimumHeight(80);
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
                    new Button(context), 2 * FlipLedgerPageBuilder.COVER_ACTION_WIDTH_DP,
                    2 * CoverScreenPolicy.composerRowDp(false),
                    2 * CoverScreenPolicy.MIN_ACTION_ROW_DP);
            composer.addView(sendAction);
            LinearLayout.LayoutParams composerParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            composerParams.topMargin = 8;
            composer.setLayoutParams(composerParams);
            View thumbBar = new View(context);
            thumbBar.setMinimumHeight(96);
            LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            thumbParams.topMargin = 8;
            thumbBar.setLayoutParams(thumbParams);
            ScoreboardLedger.Row failed = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("An extraordinarily long model name that wraps",
                            "", "Failed", null, null, true, 0, false, null, false, "gpu")),
                    true).get(0);
            ScoreboardLedger.Row working = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("An extraordinarily long model name that wraps",
                            "", "Working", null, null, true, 0, false, null, false, "gpu")),
                    true).get(0);
            FlipLedgerPolicy.CoverBudget initialBudget = FlipLedgerPageBuilder.measuredCoverBudget(
                    masthead, composer, null, budgetAskLabel, content, panel, body,
                    scoreboard, scoreboard, List.of(), "Ready to ask", 748,
                    FlipLedgerPageBuilder.contentWidth(content, 748), 720, 0, 0, 2);
            LinearLayout initialPage = new LinearLayout(context);
            initialPage.setPadding(0, 2 * Space.S, 0, 0);
            initialPage.addView(masthead);
            initialPage.addView(composer);
            initialPage.addView(content);
            initialPage.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (initialBudget.stackDp() > 360 || initialPage.getMeasuredHeight() > 720
                    || Math.abs(initialPage.getMeasuredHeight() - 2 * initialBudget.stackDp()) > 1
                    || panel.getVisibility() != View.VISIBLE) {
                throw new AssertionError("Initial cover budget failed before the dock exists: "
                        + initialBudget + ", measured " + initialPage.getMeasuredHeight());
            }
            initialPage.removeAllViews();
            Button laneRetry = new Button(context);
            laneRetry.setText("Retry");
            laneRetry.setContentDescription("Retry this model");
            final boolean[] tapped = {false};
            for (boolean retryVisible : new boolean[]{false, true}) {
                ScoreboardLedger.Row row = retryVisible ? failed : working;
                FlipLedgerPageBuilder.updateCoverRetry(panelRetry, row, laneRetry, false,
                        view -> tapped[0] = true);
                scoreboard.setRowRetries(retryVisible ? Map.of(row.pane,
                        new ScoreboardView.RowRetry("Retry this model", true)) : Map.of());
                FlipLedgerPolicy.CoverBudget fitted = FlipLedgerPageBuilder.measuredCoverBudget(
                        masthead, composer, thumbBar, budgetAskLabel, content, panel, body,
                        scoreboard, scoreboard, List.of(row),
                        "A long status with complete words across the panel",
                        748, FlipLedgerPageBuilder.contentWidth(content, 748), 720, 0, 0, 2);
                if (FlipLedgerPageBuilder.contentWidth(content, 748) != 676
                        || panel.getMeasuredWidth() != 660) {
                    throw new AssertionError("Cover measurement ignored container padding or margins");
                }
                LinearLayout page = new LinearLayout(context);
                page.setPadding(0, 2 * Space.S, 0, 0);
                page.addView(masthead);
                page.addView(composer);
                page.addView(thumbBar);
                page.addView(content);
                page.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                if (fitted.stackDp() > 360 || page.getMeasuredHeight() > 720
                        || Math.abs(page.getMeasuredHeight() - 2 * fitted.stackDp()) > 1
                        || scoreboard.getChildCount() != 2 + 2 * fitted.scoreboardRows()
                        || scoreboard.getVisibility() != (fitted.scoreboardRows() > 0
                                ? View.VISIBLE : View.GONE)
                        || panel.getVisibility() != View.VISIBLE
                        || body.getVisibility() != (fitted.bodyLines() > 0
                                ? View.VISIBLE : View.GONE)
                        || budgetAskLabel.getVisibility() != (fitted.askLabel() ? View.VISIBLE : View.GONE)
                        || panelRetry.getVisibility() != (retryVisible ? View.VISIBLE : View.GONE)
                        || retryVisible && panelRetry.getMeasuredHeight() < 96) {
                    throw new AssertionError("Cover stack clipped at font scale " + scale
                            + " with Retry " + retryVisible + ": " + fitted
                            + ", measured " + page.getMeasuredHeight()
                            + ", panel " + panel.getVisibility() + "/"
                            + panel.getMeasuredHeight());
                }
                if (retryVisible && (!panelRetry.isEnabled() || !panelRetry.performClick()
                        || !tapped[0])) {
                    throw new AssertionError("Failed lane lost its cover Retry");
                }
                page.removeAllViews();
            }
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, working, laneRetry, false, null);
            sendAction.setText("Stop");
            prompt.setText("A streaming question above the working results");
            composer.setPadding(0, 55, 0, 0);
            FlipLedgerPolicy.CoverBudget streaming = FlipLedgerPageBuilder.measuredCoverBudget(
                    masthead, composer, thumbBar, budgetAskLabel, content, panel, body,
                    scoreboard, scoreboard, List.of(failed),
                    FlipLedgerPolicy.coverBody(false, "", working, "", ""),
                    748, FlipLedgerPageBuilder.contentWidth(content, 748), 720, 0, 0, 2);
            LinearLayout streamingPage = new LinearLayout(context);
            streamingPage.setPadding(0, 2 * Space.S, 0, 0);
            streamingPage.addView(masthead);
            streamingPage.addView(composer);
            streamingPage.addView(thumbBar);
            streamingPage.addView(content);
            streamingPage.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (streaming.scoreboardRows() != 0 || scoreboard.getVisibility() != View.GONE
                    || panel.getVisibility() != View.VISIBLE
                    || streamingPage.getMeasuredHeight() > 720) {
                throw new AssertionError("Streaming cover left a partial scoreboard row: "
                        + streaming + ", measured " + streamingPage.getMeasuredHeight());
            }
            streamingPage.removeAllViews();
            sendAction.setText("Send");
            prompt.setText("Question");
            composer.setPadding(0, 0, 0, 0);
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, failed, laneRetry, false,
                    view -> tapped[0] = true);
            LayoutPreference preference = new LayoutPreference(new SharedPreferences() {
                private String value = LayoutChoice.FRONT_PAGE.id;
                public String getString(String key, String fallback) { return value; }
                public Editor edit() { return new Editor() {
                    public Editor putString(String key, String next) { value = next; return this; }
                    public void apply() {}
                }; }
            });
            BusSpineLayout bus = new BusSpineLayout(context, true, stop -> {});
            List<BusSpineModel.Stop> busStops = List.of(
                    new BusSpineModel.Stop(BusSpineModel.Kind.MAC_MODEL, "Nemotron Bolt",
                            "Working", "—", 0, "", false, FrameStatePolicy.State.ANSWERING),
                    new BusSpineModel.Stop(BusSpineModel.Kind.PHONE_MODEL, "Phone model",
                            "Working", "—", 0, "", false, FrameStatePolicy.State.ANSWERING));
            bus.setStops(busStops,
                    0, 0, 0, 0, scale, 16, 12);
            LinearLayout.LayoutParams busParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            busParams.topMargin = 2 * Space.S;
            content.addView(bus, busParams);
            DisplayLayoutSlot slot = new DisplayLayoutSlot(preference, scoreboard, bus);
            for (LayoutChoice choice : new LayoutChoice[]{LayoutChoice.BUS, LayoutChoice.MIXED}) {
                slot.select(choice);
                bus.setMixed(choice == LayoutChoice.MIXED, false);
                bus.setStops(busStops, 0, 0, 0, 0, scale, 16, 12);
                FlipLedgerPolicy.CoverBudget busBudget = FlipLedgerPageBuilder.measuredCoverBudget(
                        masthead, composer, thumbBar, budgetAskLabel, content, panel, body,
                        scoreboard, bus, List.of(failed), "Status", 748,
                        FlipLedgerPageBuilder.contentWidth(content, 748), 720, 0, 0, 2);
                LinearLayout page = new LinearLayout(context);
                page.setPadding(0, 2 * Space.S, 0, 0);
                page.addView(masthead);
                page.addView(composer);
                page.addView(thumbBar);
                page.addView(content);
                page.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                if (page.getMeasuredHeight() > 720
                        || bus.getVisibility() != (busBudget.scoreboardRows() > 0
                                ? View.VISIBLE : View.GONE)) {
                    throw new AssertionError("Bus cover budget omitted the visible surface: "
                            + page.getMeasuredHeight() + " px, " + busBudget
                            + ", visibility " + bus.getVisibility());
                }
                View firstRow = choice == LayoutChoice.BUS ? bus.getChildAt(0)
                        : ((LinearLayout) bus.getChildAt(0)).getChildAt(1);
                View secondRow = choice == LayoutChoice.BUS ? bus.getChildAt(1)
                        : ((LinearLayout) bus.getChildAt(1)).getChildAt(1);
                if (busBudget.scoreboardRows() > 0
                        && (firstRow.getVisibility() != View.VISIBLE
                        || secondRow.getVisibility() != View.GONE)) {
                    throw new AssertionError("Bus rows did not follow the cover budget");
                }
                page.removeAllViews();
                if (scoreboard.getVisibility() != View.GONE) {
                    throw new AssertionError("Cover update overrode display layout");
                }
            }
            slot.select(LayoutChoice.FRONT_PAGE);
            if (scoreboard.getVisibility() != View.VISIBLE) {
                throw new AssertionError("Front Page did not show the scoreboard");
            }
            View tallThumb = new View(context);
            tallThumb.setMinimumHeight(350);
            FlipLedgerPageBuilder.measuredCoverBudget(masthead, composer, tallThumb,
                    budgetAskLabel, content, panel, body, scoreboard, scoreboard,
                    List.of(failed), "Status", 748,
                    FlipLedgerPageBuilder.contentWidth(content, 748), 720, 0, 0, 2);
            LinearLayout reducedPage = new LinearLayout(context);
            reducedPage.setPadding(0, 2 * Space.S, 0, 0);
            reducedPage.addView(masthead);
            reducedPage.addView(composer);
            reducedPage.addView(tallThumb);
            reducedPage.addView(content);
            reducedPage.measure(View.MeasureSpec.makeMeasureSpec(748, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (panel.getVisibility() != View.GONE || scoreboard.getVisibility() != View.GONE
                    || reducedPage.getMeasuredHeight() > 720) {
                throw new AssertionError("Oversized cover left a partial surface visible: "
                        + panel.getVisibility() + "/" + scoreboard.getVisibility()
                        + "/" + reducedPage.getMeasuredHeight());
            }
            reducedPage.removeAllViews();
            ScoreboardLedger.Row stopped = ScoreboardLedger.rows(List.of(
                    new NewspaperSummary.Lane("Stopped model", "", "Stopped", null, null,
                            true, 0, false, null, false, "phone")), true).get(0);
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, false,
                    view -> tapped[0] = true);
            if (panelRetry.getVisibility() != View.VISIBLE || !panelRetry.isEnabled()) {
                throw new AssertionError("Stopped lane lost its cover Retry");
            }
            laneRetry.setText("Retry stopped answer");
            laneRetry.setContentDescription("Retry the stopped model");
            laneRetry.setVisibility(View.GONE);
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, false,
                    view -> tapped[0] = true);
            if (panelRetry.getVisibility() != View.GONE || panelRetry.isEnabled()) {
                throw new AssertionError("Hidden lane Retry stayed available on the cover");
            }
            laneRetry.setVisibility(View.VISIBLE);
            laneRetry.setEnabled(RetryControls.laneEnabled(stopped.pane, false,
                    false, true, false, false));
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, false,
                    view -> tapped[0] = true);
            if (panelRetry.getVisibility() != View.VISIBLE || panelRetry.isEnabled()
                    || !"Retry stopped answer".contentEquals(panelRetry.getText())
                    || !"Retry the stopped model".contentEquals(
                            panelRetry.getContentDescription())) {
                throw new AssertionError("Cover Retry did not mirror the lane Retry");
            }
            laneRetry.setEnabled(true);
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, true,
                    view -> tapped[0] = true);
            if (panelRetry.isEnabled()) {
                throw new AssertionError("Cover Retry stayed enabled offline");
            }
            FlipLedgerPageBuilder.updateCoverRetry(panelRetry, stopped, laneRetry, false,
                    view -> tapped[0] = true);
            laneRetry.setEnabled(false);
            FlipLedgerPageBuilder.syncCoverRetry(panelRetry, laneRetry, false);
            if (panelRetry.isEnabled()) {
                throw new AssertionError("Cover Retry stayed enabled after the lane Retry changed");
            }
        }
        DesignTokens.active = null;
    }
}
