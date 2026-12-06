package android.widget;

public class Button extends TextView {
    public Button() { super(); }
    public Button(android.content.Context context) { super(context); }
    @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
}
