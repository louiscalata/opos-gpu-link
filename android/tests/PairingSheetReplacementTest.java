package os.opos.launcher;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PairingSheetReplacementTest {
    public static void main(String[] args) {
        verifyReplacements(false);
        verifyReplacements(true);
    }

    private static void verifyReplacements(boolean cover) {
        Context context = new Context();
        Typography typography = new Typography(context);
        LinearLayout panel = new LinearLayout(context);
        LinearLayout body = new LinearLayout(context);
        TextView message = new TextView(context);
        TextView countdown = new TextView(context);
        body.addView(message);
        body.addView(countdown);
        panel.addView(body);
        LinearLayout legacyActions = new LinearLayout(context);
        Button legacyAllow = new Button(context);
        legacyAllow.setId(R.id.allow_pc);
        legacyActions.addView(legacyAllow);
        Button legacyDeny = new Button(context);
        legacyDeny.setId(R.id.deny_pc);
        legacyActions.addView(legacyDeny);
        legacyActions.setVisibility(View.GONE);
        panel.addView(legacyActions);

        LinearLayout previous = null;
        for (String code : new String[] {"123456", "234567", "345678"}) {
            PairingSheetModel model = PairingSheetModel.create("MacBook", code,
                    PairingSheetModel.COVER_WIDTH_DP, PairingSheetModel.COVER_HEIGHT_DP, 1f);
            StringBuilder clicks = new StringBuilder();
            LinearLayout sheet = PairingSheetBuilder.build(context, model, typography, cover,
                    0, 0, () -> clicks.append('A'), () -> clicks.append('D'));

            PairingSheetBuilder.replace(body, sheet, message, countdown);

            check(body.getChildCount() == 1 && body.getChildAt(0) == sheet,
                    "Only the current sheet belongs in the body");
            check(message.getParent() == sheet && countdown.getParent() == sheet,
                    "Both status views belong to the current sheet");
            if (previous != null) {
                check(previous.getParent() == null
                        && previous.indexOfChild(message) == -1
                        && previous.indexOfChild(countdown) == -1,
                        "The old sheet must release both status views");
            }
            View title = panel.findViewById(R.id.pairing_header);
            TextView codeView = (TextView) panel.findViewById(R.id.pairing_code);
            Button allow = (Button) panel.findViewById(R.id.allow_pc);
            Button deny = (Button) panel.findViewById(R.id.deny_pc);
            check(title == sheet.findViewById(R.id.pairing_header)
                    && codeView == sheet.findViewById(R.id.pairing_code)
                    && model.code.contentEquals(codeView.getText())
                    && allow == sheet.findViewById(R.id.allow_pc)
                    && deny == sheet.findViewById(R.id.deny_pc),
                    "Lookups must resolve to the current sheet's title, code and actions");
            check(allow.isEnabled() && deny.isEnabled(), "New actions must start enabled");
            deny.performClick();
            allow.performClick();
            check("DA".contentEquals(clicks), "New actions must call their own listeners");
            allow.setEnabled(false);
            deny.setEnabled(false);
            previous = sheet;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
