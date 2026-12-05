package os.opos.launcher;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the active Flip cover panel and configures the inner answer headings. */
final class FlipLedgerPageBuilder {
    private FlipLedgerPageBuilder() {}

    static LinearLayout coverPanel(Context context, TextView label, TextView body,
                                   Drawable background, float density) {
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

    static void applyCoverBudget(TextView askLabel, TextView body, ScoreboardView scoreboard,
                                 FlipLedgerPolicy.CoverBudget budget) {
        if (askLabel != null) askLabel.setVisibility(budget.askLabel() ? View.VISIBLE : View.GONE);
        body.setMaxLines(budget.bodyLines());
        scoreboard.setVisibility(budget.scoreboardRows() == 0 ? View.GONE : View.VISIBLE);
    }

    static void coverActions(Button send, Button stop, Button ask,
                             int widthPx, int heightPx, int floorPx) {
        for (Button action : new Button[]{send, stop, ask}) {
            FlipLedgerViews.coverAction(action, widthPx, heightPx, floorPx);
        }
    }

    static void innerHeading(TextView heading, String title, boolean inner) {
        if (inner) heading.setText(title);
        FlipLedgerViews.heading(heading, inner);
    }
}
