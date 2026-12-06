package os.opos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Builds the active Flip cover panel and configures the inner answer headings. */
final class FlipLedgerPageBuilder {
    static final int COVER_ACTION_WIDTH_DP = 84;

    private FlipLedgerPageBuilder() {}

    static LinearLayout coverPanel(Context context, TextView label, TextView body,
                                   Button retry, Drawable background, float density) {
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(Math.round(Space.L * density), Math.round(Space.S * density),
                Math.round(Space.L * density), Math.round(Space.S * density));
        panel.setBackground(background);
        panel.setMinimumHeight(Math.round(FlipLedgerPolicy.PANEL_MIN_DP * density));
        panel.setFocusable(true);
        label.setAccessibilityHeading(true);
        body.setPadding(0, Math.round(Space.S * density), 0, 0);
        FlipLedgerViews.coverBody(body);
        panel.addView(label);
        panel.addView(body);
        retry.setMinimumHeight(Math.round(CoverScreenPolicy.MIN_ACTION_ROW_DP * density));
        retry.setMinHeight(Math.round(CoverScreenPolicy.MIN_ACTION_ROW_DP * density));
        retry.setVisibility(View.GONE);
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        retryParams.topMargin = Math.round(Space.S * density);
        panel.addView(retry, retryParams);
        return panel;
    }

    static void attachCover(LinearLayout content, View question, LinearLayout panel,
                            ScoreboardView scoreboard, float density) {
        int index = content.indexOfChild(question) + 1;
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        panelParams.topMargin = Math.round(Space.S * density);
        content.addView(panel, index, panelParams);
        LinearLayout.LayoutParams scoreboardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        scoreboardParams.topMargin = Math.round(Space.S * density);
        content.addView(scoreboard, index + 1, scoreboardParams);
    }

    static LinearLayout buildCoverPage(Context context, LinearLayout content, View question,
            TextView label, TextView body, Button retry, ScoreboardView scoreboard,
            Drawable background, float density) {
        LinearLayout panel = coverPanel(context, label, body, retry, background, density);
        attachCover(content, question, panel, scoreboard, density);
        return panel;
    }

    static FlipLedgerPolicy.CoverBudget measuredCoverBudget(View masthead, View composer,
            View thumbBar, TextView askLabel, LinearLayout content, LinearLayout panel,
            TextView body, ScoreboardView scoreboard, View surface,
            List<ScoreboardLedger.Row> candidateRows,
            String fullBody, int outerWidthPx, int contentWidthPx, int heightPx,
            int resultsViewportPx, int dockReservePx, float density) {
        int outerWidth = Math.max(1, outerWidthPx);
        int width = Math.max(1, contentWidthPx);
        int height = Math.max(1, heightPx);
        panel.setVisibility(View.VISIBLE);
        body.setVisibility(View.VISIBLE);
        int maxRows = surface instanceof BusSpineLayout bus
                ? Math.min(1, bus.stops().size()) : Math.min(1, candidateRows.size());
        for (int lines = FlipLedgerPolicy.COVER_BODY_LINES; lines >= 1; lines--) {
            for (int rows = maxRows; rows >= 0; rows--) {
                for (boolean showAsk : new boolean[]{true, false}) {
                    if (askLabel != null) askLabel.setVisibility(showAsk ? View.VISIBLE : View.GONE);
                    body.setMaxLines(lines);
                    body.setText(FlipLedgerViews.fitCoverBody(body, fullBody,
                            width - panel.getPaddingLeft() - panel.getPaddingRight()));
                    configureScoreboard(scoreboard, rows, density);
                    scoreboard.setRows(ScoreboardLedger.display(candidateRows.subList(0,
                            Math.min(rows, candidateRows.size())), true));
                    if (surface instanceof BusSpineLayout bus) bus.limitCoverRows(rows);
                    surface.setVisibility(rows > 0 ? View.VISIBLE : View.GONE);
                    int stack = measuredStack(masthead, composer, thumbBar, content, outerWidth,
                            density);
                    if (stack <= height && fitsAboveDock(masthead, composer, thumbBar,
                            content, outerWidth, height, resultsViewportPx, dockReservePx,
                            density)) {
                        return new FlipLedgerPolicy.CoverBudget(showAsk, lines, rows,
                                Math.round(stack / density));
                    }
                }
            }
        }
        if (askLabel != null) askLabel.setVisibility(View.GONE);
        body.setMaxLines(1);
        body.setText(FlipLedgerViews.fitCoverBody(body, fullBody,
                width - panel.getPaddingLeft() - panel.getPaddingRight()));
        configureScoreboard(scoreboard, 0, density);
        scoreboard.setRows(ScoreboardLedger.display(candidateRows.subList(0, 0), true));
        if (surface instanceof BusSpineLayout bus) bus.limitCoverRows(0);
        surface.setVisibility(View.GONE);
        int stack = measuredStack(masthead, composer, thumbBar, content, outerWidth, density);
        if (stack > height || (DesignTokens.active != null
                && !fitsAboveDock(masthead, composer, thumbBar, content, outerWidth,
                        height, resultsViewportPx, dockReservePx, density))) {
            body.setVisibility(View.GONE);
            stack = measuredStack(masthead, composer, thumbBar, content, outerWidth, density);
        }
        if (stack <= height && fitsAboveDock(masthead, composer, thumbBar, content,
                outerWidth, height, resultsViewportPx, dockReservePx, density)) {
            return new FlipLedgerPolicy.CoverBudget(false, body.getVisibility() == View.GONE
                    ? 0 : 1, 0, Math.round(stack / density));
        }
        panel.setVisibility(View.GONE);
        stack = measuredStack(masthead, composer, thumbBar, content, outerWidth, density);
        return new FlipLedgerPolicy.CoverBudget(false, 1, 0, Math.round(stack / density));
    }

    private static int measuredStack(View masthead, View composer, View thumbBar,
                                     LinearLayout content, int width, float density) {
        return Math.round(Space.S * density)
                + measuredHeight(masthead, width) + verticalMargins(masthead)
                + measuredHeight(composer, width) + verticalMargins(composer)
                + measuredHeight(thumbBar, width) + verticalMargins(thumbBar)
                + measuredHeight(content, width) + verticalMargins(content);
    }

    private static boolean fitsAboveDock(View masthead, View composer, View thumbBar,
            LinearLayout content, int width, int height, int resultsViewportPx,
            int dockReservePx, float density) {
        int dockHeight = measuredHeight(composer, width) + verticalMargins(composer)
                + measuredHeight(thumbBar, width) + verticalMargins(thumbBar);
        int available = height - Math.max(dockHeight, dockReservePx)
                - measuredHeight(masthead, width) - verticalMargins(masthead)
                - Math.round(Space.S * density);
        if (resultsViewportPx > 0) available = Math.min(available, resultsViewportPx);
        return measuredHeight(content, width) + verticalMargins(content) <= available;
    }

    static boolean hideOverflowingSurface(LinearLayout content, View surface,
            int resultsViewportPx) {
        if (DesignTokens.active == null || resultsViewportPx <= 0
                || surface.getVisibility() != View.VISIBLE
                || content.getHeight() <= resultsViewportPx) return false;
        if (surface instanceof BusSpineLayout bus) bus.limitCoverRows(0);
        surface.setVisibility(View.GONE);
        return true;
    }

    static int contentWidth(LinearLayout content, int fallbackWidth) {
        int width = content.getWidth();
        if (width <= 0) {
            width = fallbackWidth;
            if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                width -= params.leftMargin + params.rightMargin;
            }
        }
        return Math.max(1, width - content.getPaddingLeft() - content.getPaddingRight());
    }

    private static int measuredHeight(View view, int width) {
        if (view == null || view.getVisibility() == View.GONE) return 0;
        int horizontalMargins = view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params
                ? params.leftMargin + params.rightMargin : 0;
        view.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, width - horizontalMargins),
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return view.getMeasuredHeight();
    }

    private static int verticalMargins(View view) {
        return view != null && view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params
                ? params.topMargin + params.bottomMargin : 0;
    }

    private static void configureScoreboard(ScoreboardView scoreboard, int rows, float density) {
        int padding = rows == 0 ? 0 : Math.round(Space.XS * density);
        scoreboard.setPadding(scoreboard.getPaddingLeft(), padding,
                scoreboard.getPaddingRight(), padding);
        if (scoreboard.getLayoutParams() instanceof LinearLayout.LayoutParams params) {
            params.topMargin = rows == 0 ? 0 : Math.round(Space.S * density);
            scoreboard.setLayoutParams(params);
        }
    }

    static void coverActions(Button send, Button stop, Button ask,
                             int widthPx, int heightPx, int floorPx) {
        for (Button action : new Button[]{send, stop, ask}) {
            FlipLedgerViews.coverAction(action, widthPx, heightPx, floorPx);
        }
    }

    static void updateCoverRetry(Button retry, ScoreboardLedger.Row row, Button laneRetry,
                                 boolean offline, View.OnClickListener action) {
        boolean available = row != null && (row.state == ScoreboardLedger.State.FAILED
                || row.state == ScoreboardLedger.State.STOPPED);
        RetryControls.mirrorLaneRetry(retry, available ? laneRetry : null, offline);
        retry.setOnClickListener(retry.getVisibility() == View.VISIBLE ? action : null);
    }

    static void syncCoverRetry(Button retry, Button laneRetry, boolean offline) {
        if (DesignTokens.active != null && retry != null
                && retry.getVisibility() == View.VISIBLE) {
            RetryControls.mirrorLaneRetry(retry, laneRetry, offline);
        }
    }

    static void innerHeading(TextView heading, String title, boolean inner) {
        if (inner) heading.setText(title);
        FlipLedgerViews.heading(heading, inner);
    }

    static LinearLayout innerTitleRow(Context context, LinearLayout card, TextView heading) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int index = card.indexOfChild(heading);
        ViewGroup.LayoutParams params = heading.getLayoutParams();
        card.removeView(heading);
        card.addView(row, index, params);
        row.addView(heading, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    record InnerAnswer(View card, TextView kicker, String heading, boolean visible) {}

    static void updateInnerPage(List<InnerAnswer> answers, boolean inner) {
        for (InnerAnswer answer : answers) {
            int visibility = answer.visible() ? View.VISIBLE : View.GONE;
            if (answer.card().getVisibility() != visibility) answer.card().setVisibility(visibility);
            if (answer.heading() != null) {
                innerHeading(answer.kicker(), answer.heading(), inner);
            }
        }
    }
}
