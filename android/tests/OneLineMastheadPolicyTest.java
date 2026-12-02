package os.opos.launcher;

public final class OneLineMastheadPolicyTest {
    public static void main(String[] args) {
        equal(48, OneLineMastheadPolicy.heightDp(1f));
        equal(56, OneLineMastheadPolicy.heightDp(1.5f));
        equal(56, OneLineMastheadPolicy.heightDp(2f));
        equal("● Phone cool", OneLineMastheadPolicy.heat("Phone", "cool"));
        equal("● Galaxy Z Flip 6 warm", OneLineMastheadPolicy.heat("Galaxy Z Flip 6", "warm"));
        android.content.Context context = new android.content.Context();
        UiPalette palette = new UiPalette(UiPalette.Theme.DARK);
        OneLineMasthead masthead = new OneLineMasthead(context, "Ready", "Phone", "cool",
                palette, 0.8f);
        android.widget.TextView title = (android.widget.TextView) masthead.getChildAt(0);
        equal(2, title.getMaxLines());
        android.widget.TextView status = (android.widget.TextView) masthead.getChildAt(1);
        equal(2, status.getMaxLines());
        masthead.setReaderMode(true);
        equal(1, title.getMaxLines());
        equal(Integer.MAX_VALUE, status.getMaxLines());
        masthead.updateStyle(palette, 1.5f);
        masthead.setReaderMode(true);
        equal(Integer.MAX_VALUE, title.getMaxLines());
        masthead.setReaderMode(false);
        equal(2, status.getMaxLines());
        equal(2, title.getMaxLines());
        System.out.println("OneLineMastheadPolicyTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
