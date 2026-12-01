package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Creates the compact pairing sheet contents inside a caller-owned panel. */
final class PairingSheetBuilder {
    private PairingSheetBuilder() {}

    static LinearLayout build(Context context, PairingSheetModel model, Typography typography,
                              boolean cover, int paper, int ink, Runnable onAllow,
                              Runnable onNotNow) {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = cover ? 12 : 24;
        page.setPadding(dp(context, pad), dp(context, cover ? 8 : 16),
                dp(context, pad), dp(context, pad));
        page.setBackgroundColor(paper);

        TextView title = new TextView(context);
        title.setId(R.id.pairing_header);
        title.setText(model.title);
        title.setTextColor(ink);
        title.setGravity(Gravity.CENTER);
        title.setTextSize(typography.headingSp());
        title.setAccessibilityHeading(true);
        title.setFocusable(true);
        typography.headline(title, typography.headingSp());
        page.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView code = new TextView(context);
        code.setId(R.id.pairing_code);
        code.setText(model.code);
        code.setTextColor(ink);
        code.setGravity(Gravity.CENTER);
        code.setTypeface(typography.jetbrainsMonoMedium);
        code.setTextSize(cover ? PairingSheetModel.COVER_CODE_SP : PairingSheetModel.INNER_CODE_SP);
        page.addView(code, new LinearLayout.LayoutParams(-1, -2));

        TextView instruction = new TextView(context);
        instruction.setId(R.id.pairing_disclosure);
        instruction.setText(model.instruction);
        instruction.setTextColor(ink);
        instruction.setGravity(Gravity.CENTER);
        typography.body(instruction, typography.bodySp());
        page.addView(instruction, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button allow = button(context, model.allow, ink, onAllow);
        allow.setId(R.id.allow_pc);
        allow.setFilterTouchesWhenObscured(true);
        Button notNow = button(context, model.notNow, ink, onNotNow);
        notNow.setId(R.id.deny_pc);
        notNow.setFilterTouchesWhenObscured(true);
        actions.addView(allow, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        actions.addView(notNow, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        page.addView(actions);
        return page;
    }

    private static Button button(Context context, String label, int ink, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(ink);
        button.setTypeface(Typeface.DEFAULT);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setOnClickListener(view -> { if (action != null) action.run(); });
        return button;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
