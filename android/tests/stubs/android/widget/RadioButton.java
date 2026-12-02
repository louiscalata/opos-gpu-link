package android.widget;

public class RadioButton extends Button {
    private boolean checked;
    public void setChecked(boolean value) { checked = value; }
    public boolean isChecked() { return checked; }
    public void setButtonTintList(android.content.res.ColorStateList colors) {}

    public RadioButton() { super(); }
    public RadioButton(android.content.Context context) { super(context); }
}
