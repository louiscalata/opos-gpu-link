package os.opos.launcher;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/** Mounts the Ledger pieces within the Duo's left page. */
final class DuoLeftPageAssembly {
    private DuoLeftPageAssembly() {}

    static int answerColumns(int widthDp, int laneCount) {
        return FormFactorLayoutPolicy.answerColumns(DeviceProfile.Kind.DUO_PANEL,
                true, false, widthDp, false, laneCount);
    }

    static void mountScoreboard(LinearLayout page, View masthead, View composer,
                                LinearLayout content, View question, View scoreboard,
                                View answers, int gridPx) {
        if (masthead.getParent() != page || composer.getParent() != page
                || content.indexOfChild(question) < 0 || content.indexOfChild(answers) < 0) {
            throw new IllegalStateException("Duo left page is incomplete");
        }
        if (scoreboard.getParent() == content) content.removeView(scoreboard);
        masthead.setPadding(gridPx, gridPx, gridPx, gridPx);
        scoreboard.setPadding(0, gridPx, 0, gridPx);
        content.addView(scoreboard, content.indexOfChild(question) + 1,
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    static void mountColumns(LinearLayout answers, LinearLayout columns,
                             LinearLayout phoneColumn, LinearLayout computerColumn,
                             View phoneHeading, View computerHeading, int gapPx) {
        columns.addView(phoneColumn, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0.5f));
        LinearLayout.LayoutParams computerParams = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0.5f);
        computerParams.leftMargin = gapPx;
        columns.addView(computerColumn, computerParams);
        LinearLayout.LayoutParams columnsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        columnsParams.topMargin = gapPx;
        answers.addView(columns, columnsParams);
        phoneColumn.addView(phoneHeading);
        computerColumn.addView(computerHeading);
    }
}
