package os.opos.launcher;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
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
        phone.setText("Phone · Galaxy Z Flip6");
        FlipLedgerViews.heading(phone, true);
        if (phone.getVisibility() != View.VISIBLE || !phone.isAccessibilityHeading()
                || !phone.getText().toString().startsWith("Phone")) {
            throw new AssertionError("Inner Phone heading missing");
        }
        TextView computer = new TextView(context);
        computer.setText("Computer · MacBook");
        FlipLedgerViews.heading(computer, true);
        if (computer.getVisibility() != View.VISIBLE || !computer.isAccessibilityHeading()
                || !computer.getText().toString().startsWith("Computer")) {
            throw new AssertionError("Inner Computer heading missing");
        }
        FlipLedgerViews.heading(phone, false);
        if (phone.getVisibility() != View.GONE) throw new AssertionError("Fold heading changed");
        for (String label : new String[]{"Send", "Stop"}) {
            Button action = new Button(context);
            action.setText(label);
            FlipLedgerViews.coverAction(action, 48);
            action.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST));
            if (action.getMeasuredWidth() < 48 || action.getMeasuredHeight() < 48
                    || action.getText().length() == 0) {
                throw new AssertionError(label + " target is too small");
            }
        }
        System.out.println("FlipLedgerViewsTest: OK");
    }
}
