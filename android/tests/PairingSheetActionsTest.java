package os.opos.launcher;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

public final class PairingSheetActionsTest {
    public static void main(String[] args) {
        checkActions(1114, 693, false);
        checkActions(1114, 720, false);
        checkActions(540, 693, false);
        checkActions(374, 360, true);
        checkActions(374, 240, true);
        checkActions(393, 851, false);
        System.out.println("PairingSheetActionsTest: OK");
    }

    private static void checkActions(int widthDp, int heightDp, boolean cover) {
        String size = widthDp + "x" + heightDp + " dp";
        Context context = new Context();
        LinearLayout footer = new LinearLayout(context);
        PairingSheetModel model = PairingSheetModel.create("482913", "Pair with Computer?",
                "Check that the same code is on the computer", "Allow", "Not now");
        StringBuilder decisions = new StringBuilder();
        PairingSheetBuilder.installActions(footer, model, 0xffffffff, 0xff000000,
                () -> decisions.append("allow"), () -> decisions.append("deny"));
        Button allow = (Button) footer.findViewById(R.id.allow_pc);
        Button notNow = (Button) footer.findViewById(R.id.deny_pc);
        checkAction(allow, model.allow, size);
        checkAction(notNow, model.notNow, size);
        PairingSheetBuilder.applyActionMetrics(footer, allow, notNow, cover);

        check(footer.getVisibility() == View.VISIBLE && footer.getChildCount() == 2, size);
        check(footer.getOrientation() == LinearLayout.HORIZONTAL, size);
        check(allow.getParent() == footer && notNow.getParent() == footer, size);
        LinearLayout.LayoutParams allowParams = (LinearLayout.LayoutParams) allow.getLayoutParams();
        LinearLayout.LayoutParams notNowParams = (LinearLayout.LayoutParams) notNow.getLayoutParams();
        check(allowParams.width == 0 && allowParams.weight == 1f, size);
        check(notNowParams.width == 0 && notNowParams.weight == 1f, size);
        check(allowParams.height == LinearLayout.LayoutParams.WRAP_CONTENT, size);
        check(notNowParams.height == LinearLayout.LayoutParams.WRAP_CONTENT, size);
        int buttonWidth = (widthDp - footer.getPaddingLeft() - footer.getPaddingRight()
                - allowParams.getMarginStart() - notNowParams.getMarginStart()) / 2;
        check(buttonWidth >= 48 && allow.getMinHeight() >= 48 && notNow.getMinHeight() >= 48, size);
        int minFooterHeight = Math.max(allow.getMinHeight(), notNow.getMinHeight())
                + footer.getPaddingTop() + footer.getPaddingBottom();
        check(minFooterHeight < heightDp, size);
        check(allow.performClick() && notNow.performClick(), size);
        check("allowdeny".contentEquals(decisions), size);
    }

    private static void checkAction(Button button, String label, String size) {
        check(button != null && label.contentEquals(button.getText()), size);
        check(button.getVisibility() == View.VISIBLE && button.isEnabled(), size);
        check(button.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_YES, size);
        check(button.getFilterTouchesWhenObscured(), size);
    }

    private static void check(boolean value, String size) {
        if (!value) throw new AssertionError("Pairing action layout failed for " + size);
    }
}
