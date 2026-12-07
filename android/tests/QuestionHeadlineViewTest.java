package os.opos.launcher;

import android.content.Context;
import android.text.SpannableString;
import android.view.View.MeasureSpec;

public final class QuestionHeadlineViewTest {
    private static final String LONG = "You asked: Why are graphics processors so useful for "
            + "running language models on a computer?";
    private static final int BASE_SP = 26;
    private static final int FLOOR_SP = 12;
    private static final int NARROW = 180;
    private static final int WIDE = 900;

    public static void main(String[] args) {
        QuestionHeadlineView headline = new QuestionHeadlineView(new Context());
        int[] restyles = {0};
        configure(headline, restyles, BASE_SP);
        require(setQuestion(headline, LONG), "new question was ignored");
        measure(headline, NARROW);
        float fitted = headline.getTextSize();
        require(fitted < BASE_SP, "first layout used the unfitted headline size");
        int height = headline.getMeasuredHeight();
        require(fitted == FLOOR_SP && height > 2 * headline.getLineHeight(),
                "long question was clipped at the fitting target");
        int fittedRestyles = restyles[0];
        int fittedLayoutRequests = headline.getLayoutRequestCount();
        for (int snapshot = 0; snapshot < 4; snapshot++) {
            require(!headline.setHeadline(LONG, () -> {
                throw new AssertionError("unchanged question was restyled");
            }), "unchanged question was reported as new");
            measure(headline, NARROW);
            require(restyles[0] == fittedRestyles, "snapshot reapplied headline typography");
            require(headline.getLayoutRequestCount() == fittedLayoutRequests,
                    "snapshot requested headline layout");
            require(headline.getMeasuredHeight() == height, "snapshot moved the answer row");
        }
        measure(headline, WIDE);
        require(headline.getTextSize() == BASE_SP, "wider layout did not restore headline size");
        measure(headline, NARROW);
        require(headline.getTextSize() == fitted, "narrower layout reused the wider fit");
        require(setQuestion(headline, "You asked: Why?"), "changed question was ignored");
        measure(headline, NARROW);
        require(headline.getTextSize() == BASE_SP, "shorter question retained the old fit");
        require(setQuestion(headline, LONG), "replacement question was ignored");
        measure(headline, NARROW);
        require(headline.getTextSize() == fitted, "replacement question flashed at base size");
        measure(headline, WIDE);
        configure(headline, restyles, 20);
        measure(headline, WIDE);
        require(headline.getTextSize() == 20, "style change did not take effect");
        headline.getResources().getDisplayMetrics().scaledDensity = 1.5f;
        configure(headline, restyles, 20);
        measure(headline, WIDE);
        require(headline.getTextSize() > 20, "larger font scale reused the old fit");
        System.out.println("QuestionHeadlineViewTest: OK");
    }

    private static void configure(QuestionHeadlineView headline, int[] restyles, int baseSp) {
        headline.configure(baseSp, FLOOR_SP, 2, 2, 48, sizeSp -> {
            restyles[0]++;
            headline.setTextSize(sizeSp);
        });
    }

    private static boolean setQuestion(QuestionHeadlineView headline, String text) {
        return headline.setHeadline(text, () -> new SpannableString(text));
    }

    private static void measure(QuestionHeadlineView headline, int width) {
        headline.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), 0);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
