package android.content;

import android.app.PendingIntent;
import android.os.Bundle;

import java.util.HashMap;
import java.util.Map;

public class Intent {
    private final String action;
    private ComponentName component;
    private final Map<String, Object> extras = new HashMap<>();

    public Intent(String action) { this.action = action; }
    public String getAction() { return action; }
    public ComponentName getComponent() { return component; }
    public String[] getStringArrayExtra(String name) { return (String[]) extras.get(name); }
    public Bundle getBundleExtra(String name) { return (Bundle) extras.get(name); }
    public PendingIntent getPendingIntentExtra(String name) { return (PendingIntent) extras.get(name); }
    public String getStringExtra(String name) { return (String) extras.get(name); }
    public boolean getBooleanExtra(String name, boolean fallback) {
        return (boolean) extras.getOrDefault(name, fallback);
    }

    public Intent setClass(Context context, Class<?> receiver) {
        return setComponent(new ComponentName(receiver.getPackageName(), receiver.getName()));
    }

    public Intent setComponent(ComponentName component) {
        this.component = component;
        return this;
    }

    public Intent putExtra(String name, String[] value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, PendingIntent value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, Bundle value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, String value) {
        extras.put(name, value);
        return this;
    }

    public Intent putExtra(String name, boolean value) {
        extras.put(name, value);
        return this;
    }
}
