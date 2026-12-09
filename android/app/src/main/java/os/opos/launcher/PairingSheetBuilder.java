package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(paper);
        frame.setStroke(dp(context, 1), ink);
        page.setBackground(frame);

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
        code.setTypeface(typography.metrics);
        code.setTextSize(cover ? PairingSheetModel.COVER_CODE_SP : PairingSheetModel.INNER_CODE_SP);

        TextView instruction = new TextView(context);
        instruction.setId(R.id.pairing_disclosure);
        instruction.setText(model.instruction);
        instruction.setTextColor(ink);
        instruction.setGravity(Gravity.CENTER);
        typography.body(instruction, typography.bodySp());
        LinearLayout.LayoutParams instructionParams = new LinearLayout.LayoutParams(-1, -2);
        instructionParams.topMargin = dp(context, 8);
        page.addView(instruction, instructionParams);
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(-1, -2);
        codeParams.topMargin = dp(context, 12);
        codeParams.bottomMargin = dp(context, 12);
        page.addView(code, codeParams);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button allow = button(context, model.allow, ink, onAllow);
        allow.setId(R.id.allow_pc);
        allow.setFilterTouchesWhenObscured(true);
        Button notNow = button(context, model.notNow, ink, onNotNow);
        notNow.setId(R.id.deny_pc);
        notNow.setFilterTouchesWhenObscured(true);
        GradientDrawable secondary = new GradientDrawable();
        secondary.setColor(paper);
        secondary.setStroke(dp(context, 1), ink);
        notNow.setBackground(secondary);
        allow.setBackgroundColor(ink);
        allow.setTextColor(paper);
        actions.addView(notNow, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams allowParams = new LinearLayout.LayoutParams(0, -2, 1);
        allowParams.leftMargin = dp(context, 8);
        actions.addView(allow, allowParams);
        page.addView(actions);
        return page;
    }

    static void replace(LinearLayout body, LinearLayout sheet, TextView message, TextView countdown) {
        body.removeAllViews();
        body.addView(sheet, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        message.setContentDescription(null);
        moveToSheet(sheet, message);
        if (countdown != null) moveToSheet(sheet, countdown);
    }

    private static void moveToSheet(LinearLayout sheet, TextView view) {
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
        sheet.addView(view);
    }

    static void layoutActions(View actions, Button allow, Button deny, boolean cover) {
        if (allow != null) setMinHeight(allow, PairingPrompt.allowMinHeightDp(cover));
        if (deny != null) setMinHeight(deny, PairingPrompt.denyMinHeightDp(cover));
        if (!(actions instanceof LinearLayout legacyActions) || allow == null || deny == null) return;
        boolean row = PairingPrompt.actionsSideBySide(cover);
        legacyActions.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (allow.getParent() != legacyActions || deny.getParent() != legacyActions) return;
        LinearLayout.LayoutParams allowParams = row
                ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams denyParams = row
                ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        int gap = dp(actions.getContext(), 8);
        if (row) denyParams.leftMargin = gap;
        else denyParams.topMargin = gap;
        allow.setLayoutParams(allowParams);
        deny.setLayoutParams(denyParams);
    }

    private static void setMinHeight(Button button, int heightDp) {
        int height = dp(button.getContext(), heightDp);
        button.setMinHeight(height);
        button.setMinimumHeight(height);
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
