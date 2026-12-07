package os.opos.launcher;

import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;

final class PairingSheetBuilderTest {
    public static void main(String[] args) {
        verifySheet(0.85f);
        verifySheet(1.5f);
        verifyLegacyActions();
    }

    private static void verifySheet(float fontScale) {
        Context context = new Context();
        context.getResources().getDisplayMetrics().scaledDensity = fontScale;
        Typography typography = new Typography(context);
        PairingSheetModel model = PairingSheetModel.create("MacBook", "482913",
                PairingSheetModel.COVER_WIDTH_DP, PairingSheetModel.COVER_HEIGHT_DP, fontScale);
        StringBuilder clicks = new StringBuilder();
        LinearLayout sheet = PairingSheetBuilder.build(context, model, typography, true,
                0, 0, () -> clicks.append('A'), () -> clicks.append('D'));
        Button allow = (Button) sheet.findViewById(R.id.allow_pc);
        Button deny = (Button) sheet.findViewById(R.id.deny_pc);
        LinearLayout row = (LinearLayout) allow.getParent();
        LinearLayout legacyActions = new LinearLayout(context);

        for (boolean cover : new boolean[] {false, true, false}) {
            typography.useCover(cover);
            typography.headline(allow, typography.headingSp());
            typography.retry(deny);
            PairingSheetBuilder.layoutActions(legacyActions, allow, deny, cover);

            check(row.getOrientation() == LinearLayout.HORIZONTAL
                    && row.getChildAt(0) == deny && row.getChildAt(1) == allow,
                    "Pairing actions must stay side by side in their own row");
            verifyWeightedAction(allow, 8, cover);
            verifyWeightedAction(deny, 0, cover);
            check(allow.getMinHeight() == PairingPrompt.allowMinHeightDp(cover)
                    && deny.getMinHeight() == PairingPrompt.denyMinHeightDp(cover),
                    "Pairing actions must keep their touch target minimums");
        }
        check(allow.getFilterTouchesWhenObscured() && deny.getFilterTouchesWhenObscured(),
                "Pairing actions must filter obscured touches");
        deny.performClick();
        allow.performClick();
        check(clicks.toString().equals("DA"), "Pairing action callbacks changed");
    }

    private static void verifyWeightedAction(Button button, int gap, boolean cover) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) button.getLayoutParams();
        check(params.width == 0 && params.weight == 1f,
                button.getText() + " must share the " + (cover ? "cover" : "inner") + " row width");
        check(params.height == LinearLayout.LayoutParams.WRAP_CONTENT,
                button.getText() + " must be able to grow with its label");
        check(params.leftMargin == gap && params.topMargin == 0,
                button.getText() + " has the wrong sheet margin");
    }

    private static void verifyLegacyActions() {
        Context context = new Context();
        LinearLayout legacyActions = new LinearLayout(context);
        Button allow = new Button(context);
        Button deny = new Button(context);
        legacyActions.addView(allow);
        legacyActions.addView(deny);

        PairingSheetBuilder.layoutActions(legacyActions, allow, deny, false);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) deny.getLayoutParams();
        check(legacyActions.getOrientation() == LinearLayout.VERTICAL
                && params.width == LinearLayout.LayoutParams.MATCH_PARENT && params.topMargin == 8,
                "Legacy inner actions must stack");

        PairingSheetBuilder.layoutActions(legacyActions, allow, deny, true);
        params = (LinearLayout.LayoutParams) deny.getLayoutParams();
        check(legacyActions.getOrientation() == LinearLayout.HORIZONTAL
                && params.width == 0 && params.weight == 1f && params.leftMargin == 8,
                "Legacy cover actions must share the row");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
