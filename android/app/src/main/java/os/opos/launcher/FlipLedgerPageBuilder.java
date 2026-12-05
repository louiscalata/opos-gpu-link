package os.opos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Collections;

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
            View thumbBar, TextView askLabel, LinearLayout panel, TextView body,
            ScoreboardView scoreboard, View bus, List<ScoreboardLedger.Row> candidateRows,
            String fullBody, int outerWidthPx, int contentWidthPx, int heightPx, float density) {
        int outerWidth = Math.max(1, outerWidthPx);
        int width = Math.max(1, contentWidthPx);
        int height = Math.max(1, heightPx);
        for (int lines = FlipLedgerPolicy.COVER_BODY_LINES; lines >= 1; lines--) {
            for (int rows = Math.min(1, candidateRows.size()); rows >= 0; rows--) {
                for (boolean showAsk : new boolean[]{true, false}) {
                    if (askLabel != null) askLabel.setVisibility(showAsk ? View.VISIBLE : View.GONE);
                    body.setMaxLines(lines);
                    body.setText(FlipLedgerViews.fitCoverBody(body, fullBody,
                            width - panel.getPaddingLeft() - panel.getPaddingRight()));
                    configureScoreboard(scoreboard, rows, density);
                    scoreboard.setRows(ScoreboardLedger.display(candidateRows.subList(0, rows), true));
                    View surface = bus != null && bus.getVisibility() == View.VISIBLE
                            ? bus : scoreboard;
                    int stack = Math.round(Space.S * density)
                            + measuredHeight(masthead, outerWidth)
                            + measuredHeight(composer, outerWidth)
                            + measuredHeight(thumbBar, outerWidth) + measuredHeight(panel, width)
                            + marginTop(panel) + marginTop(surface)
                            + measuredHeight(surface, width);
                    if (stack <= height) {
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
        scoreboard.setRows(ScoreboardLedger.display(Collections.emptyList(), true));
        View surface = bus != null && bus.getVisibility() == View.VISIBLE
                ? bus : scoreboard;
        int stack = Math.round(Space.S * density) + measuredHeight(masthead, outerWidth)
                + measuredHeight(composer, outerWidth) + measuredHeight(thumbBar, outerWidth)
                + measuredHeight(panel, width) + marginTop(panel) + marginTop(surface)
                + measuredHeight(surface, width);
        return new FlipLedgerPolicy.CoverBudget(false, 1, 0, Math.round(stack / density));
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

    private static int marginTop(View view) {
        return view.getLayoutParams() instanceof LinearLayout.LayoutParams params
                ? params.topMargin : 0;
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

    static void innerHeading(TextView heading, String title, boolean inner) {
        if (inner) heading.setText(title);
        FlipLedgerViews.heading(heading, inner);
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
