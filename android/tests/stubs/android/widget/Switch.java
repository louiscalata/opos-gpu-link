package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;

public class Switch extends Button {
    public interface Listener {
        void onCheckedChanged(Switch button, boolean checked);
    }

    private boolean checked;
    private Listener listener;

    public Switch(Context context) { super(context); }

    public void setChecked(boolean checked) {
        if (this.checked == checked) return;
        this.checked = checked;
        if (listener != null) listener.onCheckedChanged(this, checked);
    }
    public void setThumbTintList(ColorStateList tint) {}
    public void setTrackTintList(ColorStateList tint) {}

    public void setOnCheckedChangeListener(Listener listener) { this.listener = listener; }
}
