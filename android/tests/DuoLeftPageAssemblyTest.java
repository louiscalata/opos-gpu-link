package os.opos.launcher;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

public final class DuoLeftPageAssemblyTest {
    public static void main(String[] args) {
        DesignTokens.active = DesignTokens.OPTION_C;
        int densityDpi = 340;
        float density = densityDpi / 160f;
        int paneWidthPx = 1350;
        int paneWidthDp = SpanPolicy.pxToDp(paneWidthPx, densityDpi);
        check(paneWidthDp == 635);
        check(DuoLeftPageAssembly.answerColumns(paneWidthDp, 2) == 2);
        check(DuoLeftPageAssembly.answerColumns(paneWidthDp, 1) == 1);

        Context context = new Context();
        FrameLayout root = new FrameLayout(context);
        LinearLayout page = new LinearLayout(context);
        root.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT, 0));
        LinearLayout masthead = new LinearLayout(context);
        LinearLayout composer = new LinearLayout(context);
        ScrollView scroll = new ScrollView(context);
        LinearLayout content = new LinearLayout(context);
        View question = new View(context);
        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> null);
        scoreboard.setRows(ScoreboardLedger.display(List.of(), true));
        LinearLayout answers = new LinearLayout(context);
        page.addView(masthead, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(composer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        scroll.addView(content);
        content.addView(question);
        content.addView(answers);
        int gridPx = Math.round(8 * density);
        DuoLeftPageAssembly.mountScoreboard(page, masthead, composer, content,
                question, scoreboard, answers, gridPx);
        check(content.indexOfChild(scoreboard) == content.indexOfChild(question) + 1);
        check(((LinearLayout.LayoutParams) scoreboard.getLayoutParams()).width
                == LinearLayout.LayoutParams.MATCH_PARENT);
        check(masthead.getPaddingLeft() == gridPx && masthead.getPaddingTop() == gridPx
                && masthead.getPaddingRight() == gridPx && masthead.getPaddingBottom() == gridPx);
        check(scoreboard.getPaddingTop() == gridPx && scoreboard.getPaddingBottom() == gridPx);

        LinearLayout columns = new LinearLayout(context);
        LinearLayout phone = new LinearLayout(context);
        LinearLayout computer = new LinearLayout(context);
        TextView phoneHeading = new TextView(context);
        TextView computerHeading = new TextView(context);
        phoneHeading.setText("Phone");
        computerHeading.setText("Computer");
        DuoLeftPageAssembly.mountColumns(answers, columns, phone, computer,
                phoneHeading, computerHeading, gridPx);
        check(answers.getChildAt(0) == columns && columns.getChildCount() == 2);
        check(phone.getChildAt(0) == phoneHeading && computer.getChildAt(0) == computerHeading);
        check(phoneHeading.getVisibility() == View.VISIBLE && computerHeading.getVisibility() == View.VISIBLE);
        check("Phone".contentEquals(phoneHeading.getText())
                && "Computer".contentEquals(computerHeading.getText()));
        LinearLayout.LayoutParams phoneParams = (LinearLayout.LayoutParams) phone.getLayoutParams();
        LinearLayout.LayoutParams computerParams = (LinearLayout.LayoutParams) computer.getLayoutParams();
        check(phoneParams.weight == 0.5f && computerParams.weight == 0.5f);
        check(computerParams.leftMargin == gridPx);
        check(((LinearLayout.LayoutParams) columns.getLayoutParams()).topMargin == gridPx);

        SpanLayoutController span = new SpanLayoutController(root, page, () -> new View(context));
        check(span.sync(SpanGeometry.of(2784, 1732, 1350, 0, 1434, 1732),
                densityDpi, SpanPolicy.pxToDp(2784, densityDpi),
                SpanPolicy.pxToDp(1732, densityDpi)));
        check(page.getLayoutParams().width == paneWidthPx);
        scoreboard.measure(View.MeasureSpec.makeMeasureSpec(paneWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        check(scoreboard.getMeasuredWidth() <= paneWidthPx);
        check(((LinearLayout.LayoutParams) columns.getLayoutParams()).width
                == LinearLayout.LayoutParams.MATCH_PARENT);
        check(root.getChildAt(1).getLayoutParams() instanceof FrameLayout.LayoutParams);
        check(((FrameLayout.LayoutParams) root.getChildAt(1).getLayoutParams()).leftMargin == 1434);
        DesignTokens.active = null;
        System.out.println("DuoLeftPageAssemblyTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
