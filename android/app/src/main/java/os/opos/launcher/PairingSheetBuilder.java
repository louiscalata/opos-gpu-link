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

    static void setModalVisibility(View pairing, View notesPage, boolean show) {
        if (pairing != null) pairing.setVisibility(show ? View.VISIBLE : View.GONE);
        if (notesPage != null) notesPage.setVisibility(show ? View.INVISIBLE : View.VISIBLE);
    }

    static void install(LinearLayout body, LinearLayout sheet, TextView message, TextView countdown) {
        // The consent notice stays last, below the request text and the countdown.
        View notice = sheet.findViewById(R.id.pairing_notice);
        int at = notice == null ? -1 : sheet.indexOfChild(notice);
        moveToSheet(sheet, message, at);
        if (countdown != null) moveToSheet(sheet, countdown, at < 0 ? -1 : at + 1);
        body.removeAllViews();
        body.addView(sheet, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private static void moveToSheet(LinearLayout sheet, TextView view, int index) {
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
        if (index < 0) sheet.addView(view);
        else sheet.addView(view, index);
    }

    static LinearLayout build(Context context, PairingSheetModel model, Typography typography,
                              boolean cover, int paper, int ink) {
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
        code.setTextSize(PairingPrompt.codeSizeSp(cover));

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

        TextView notice = new TextView(context);
        notice.setId(R.id.pairing_notice);
        notice.setText(model.notice);
        notice.setTextColor(ink);
        notice.setGravity(Gravity.CENTER);
        typography.body(notice, typography.bodySp());
        LinearLayout.LayoutParams noticeParams = new LinearLayout.LayoutParams(-1, -2);
        noticeParams.topMargin = dp(context, 20);
        page.addView(notice, noticeParams);
        return page;
    }

    static void installActions(LinearLayout actions, PairingSheetModel model, int paper, int ink,
                               Runnable onAllow, Runnable onNotNow) {
        Context context = actions.getContext();
        actions.removeAllViews();
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button allow = button(context, model.allow, ink, onAllow);
        allow.setId(R.id.allow_pc);
        Button notNow = button(context, model.notNow, ink, onNotNow);
        notNow.setId(R.id.deny_pc);
        GradientDrawable secondary = new GradientDrawable();
        secondary.setColor(paper);
        secondary.setStroke(dp(context, 1), ink);
        notNow.setBackground(secondary);
        allow.setBackgroundColor(ink);
        allow.setTextColor(paper);
        actions.addView(notNow, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams allowParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        allowParams.setMarginStart(dp(context, Space.S));
        actions.addView(allow, allowParams);
    }

    static void applyActionMetrics(LinearLayout actions, Button allow, Button notNow, boolean cover) {
        Context context = actions.getContext();
        int pad = dp(context, PairingPrompt.paddingDp(cover));
        actions.setPadding(pad, dp(context, cover ? Space.XS : Space.S), pad, pad);
        int minHeight = dp(context, Math.max(
                PairingPrompt.allowMinHeightDp(cover), PairingPrompt.denyMinHeightDp(cover)));
        setMinHeight(allow, minHeight);
        setMinHeight(notNow, minHeight);
    }

    private static void setMinHeight(Button button, int height) {
        button.setMinHeight(height);
        button.setMinimumHeight(height);
    }

    private static Button button(Context context, String label, int ink, Runnable action) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(ink);
        button.setTypeface(Typeface.DEFAULT);
        button.setFilterTouchesWhenObscured(true);
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        button.setOnClickListener(view -> { if (action != null) action.run(); });
        return button;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
