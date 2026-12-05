package os.opos.launcher;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class PairingSheetInstallTest {
    public static void main(String[] args) {
        Context context = new Context();
        LinearLayout body = new LinearLayout(context);
        TextView message = new TextView(context);
        TextView countdown = new TextView(context);
        body.addView(message);
        body.addView(countdown);

        LinearLayout first = build(context, "482913");
        PairingSheetBuilder.install(body, first, message, countdown);
        check(body.getChildCount() == 1 && body.getChildAt(0) == first);
        checkOnlyParent(first, message);
        checkOnlyParent(first, countdown);

        LinearLayout second = build(context, "123456");
        PairingSheetBuilder.install(body, second, message, countdown);
        check(body.getChildCount() == 1 && body.getChildAt(0) == second);
        check(first.getParent() == null);
        check(first.indexOfChild(message) == -1 && first.indexOfChild(countdown) == -1);
        checkOnlyParent(second, message);
        checkOnlyParent(second, countdown);
        TextView code = (TextView) second.findViewById(R.id.pairing_code);
        check("123 456".contentEquals(code.getText()));

        checkModalVisibility(context);
        System.out.println("PairingSheetInstallTest: OK");
    }

    private static void checkModalVisibility(Context context) {
        LinearLayout host = new LinearLayout(context);
        View pairing = new View(context);
        LinearLayout notesPage = new LinearLayout(context);
        TextView draft = new TextView(context);
        draft.setText("Unfinished note");
        notesPage.addView(draft);
        host.addView(pairing);
        host.addView(notesPage);

        PairingSheetBuilder.setModalVisibility(pairing, notesPage, false);
        check(pairing.getVisibility() == View.GONE && notesPage.getVisibility() == View.VISIBLE);
        PairingSheetBuilder.setModalVisibility(pairing, notesPage, true);
        check(pairing.getVisibility() == View.VISIBLE && notesPage.getVisibility() == View.INVISIBLE);
        PairingSheetBuilder.setModalVisibility(pairing, notesPage, false);
        check(pairing.getVisibility() == View.GONE && notesPage.getVisibility() == View.VISIBLE);
        check(host.getChildAt(0) == pairing && host.getChildAt(1) == notesPage);
        check(draft.getParent() == notesPage && "Unfinished note".contentEquals(draft.getText()));
    }

    private static LinearLayout build(Context context, String code) {
        PairingSheetModel model = PairingSheetModel.create(code, "Pair with Computer?",
                "Check that the same code is on the computer", "Allow", "Not now");
        return PairingSheetBuilder.build(context, model, new Typography(context),
                false, 0xffffffff, 0xff000000);
    }

    private static void checkOnlyParent(LinearLayout parent, View child) {
        check(child.getParent() == parent);
        int count = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            if (parent.getChildAt(i) == child) count++;
        }
        check(count == 1);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
