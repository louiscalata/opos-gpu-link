package os.opos.launcher;

import android.content.Context;
import android.content.res.Resources;
import android.util.DisplayMetrics;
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

        DisplayMetrics metrics = new DisplayMetrics();
        metrics.density = density;
        metrics.scaledDensity = density;
        Resources resources = new Resources() {
            @Override public DisplayMetrics getDisplayMetrics() { return metrics; }
        };
        Context context = new Context() {
            @Override public Resources getResources() { return resources; }
        };
        FrameLayout root = new FrameLayout(context);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT, 0));
        LinearLayout masthead = new LinearLayout(context);
        masthead.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(context, "Ask");
        masthead.addView(title);
        LinearLayout composer = new LinearLayout(context);
        composer.setOrientation(LinearLayout.VERTICAL);
        TextView prompt = text(context, "Ask the phone and computer");
        composer.addView(prompt);
        ScrollView scroll = new ScrollView(context);
        scroll.setOrientation(LinearLayout.VERTICAL);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView question = text(context, "How do the answers compare?");
        Typography typography = new Typography(context);
        ScoreboardView scoreboard = new ScoreboardView(context, typography, typography.metrics,
                0, 0, 0, row -> null);
        scoreboard.setRows(ScoreboardLedger.display(List.of(), true));
        LinearLayout answers = new LinearLayout(context);
        answers.setOrientation(LinearLayout.VERTICAL);
        page.addView(masthead, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(composer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        content.addView(question, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        content.addView(answers, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        int gridPx = Math.round(8 * density);
        DuoLeftPageAssembly.padComposer(composer, true, Math.round(12 * density), gridPx,
                Math.round(4 * density));
        DuoLeftPageAssembly.padPrompt(prompt, true, Math.round(12 * density),
                Math.round(12 * density));
        int activeBottom = NotesSheet.contentBottomPad(0, 0, 0,
                Math.round(DuoLeftPageAssembly.resultsBottomGapDp(true) * density));
        DuoLeftPageAssembly.padResults(content, true, Math.round(12 * density),
                Math.round(4 * density), activeBottom);
        TextView byline = text(context, "Phone · 7 words");
        DuoLeftPageAssembly.padByline(byline, true, Math.round(4 * density));
        check(composer.getPaddingLeft() == gridPx && composer.getPaddingTop() == gridPx
                && composer.getPaddingBottom() == gridPx);
        check(prompt.getPaddingLeft() == gridPx && prompt.getPaddingTop() == gridPx);
        check(content.getPaddingLeft() == gridPx && content.getPaddingTop() == gridPx
                && content.getPaddingBottom() == gridPx);
        check(byline.getPaddingTop() == gridPx && byline.getPaddingBottom() == gridPx);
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
        phone.setOrientation(LinearLayout.VERTICAL);
        LinearLayout computer = new LinearLayout(context);
        computer.setOrientation(LinearLayout.VERTICAL);
        TextView phoneHeading = new TextView(context);
        TextView computerHeading = new TextView(context);
        phoneHeading.setText("Phone");
        computerHeading.setText("Computer");
        phoneHeading.setTextSize(16);
        computerHeading.setTextSize(16);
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
        phone.addView(text(context, "Phone answer"));
        computer.addView(text(context, "Computer answer"));

        int width = View.MeasureSpec.makeMeasureSpec(paneWidthPx, View.MeasureSpec.EXACTLY);
        page.measure(width, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        page.layout(0, 0, paneWidthPx, page.getMeasuredHeight());
        check(page.getMeasuredWidth() == paneWidthPx && page.getMeasuredHeight() <= 1800);
        check(title.getWidth() > 0 && prompt.getWidth() > 0 && question.getWidth() > 0);
        check(masthead.getHeight() > 0 && composer.getHeight() > 0 && answers.getHeight() > 0);
        check(columns.getWidth() <= paneWidthPx - 2 * gridPx);
        check(phone.getWidth() > 0 && computer.getWidth() > 0);
        check(phone.getRight() + computerParams.leftMargin <= computer.getLeft());
        check(computer.getRight() <= columns.getWidth());
        check(phoneHeading.getWidth() > 0 && computerHeading.getWidth() > 0);

        DuoLeftPageAssembly.padComposer(composer, false, Math.round(12 * density),
                Math.round(4 * density), Math.round(4 * density));
        DuoLeftPageAssembly.padPrompt(prompt, false, Math.round(12 * density),
                Math.round(12 * density));
        int defaultBottom = NotesSheet.contentBottomPad(0, 0, 0,
                Math.round(DuoLeftPageAssembly.resultsBottomGapDp(false) * density));
        DuoLeftPageAssembly.padResults(content, false, Math.round(12 * density),
                Math.round(4 * density), defaultBottom);
        DuoLeftPageAssembly.padByline(byline, false, Math.round(4 * density));
        check(composer.getPaddingLeft() == Math.round(12 * density)
                && composer.getPaddingTop() == Math.round(4 * density));
        check(prompt.getPaddingLeft() == Math.round(12 * density)
                && prompt.getPaddingTop() == Math.round(12 * density));
        check(content.getPaddingTop() == Math.round(4 * density)
                && content.getPaddingBottom() == Math.round(6 * density));
        check(byline.getPaddingTop() == Math.round(4 * density));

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

    private static TextView text(Context context, String value) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(16);
        return view;
    }
}
