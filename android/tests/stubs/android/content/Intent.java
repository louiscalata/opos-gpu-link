package android.content;

import java.util.HashMap;
import java.util.Map;

public class Intent {
    private final String action;
    private ComponentName component;
    private final Map<String, Object> extras = new HashMap<>();

    public Intent(String action) { this.action = action; }
    public String getAction() { return action; }
    public ComponentName getComponent() { return component; }
    public String getStringExtra(String name) { return (String) extras.get(name); }
    public boolean getBooleanExtra(String name, boolean fallback) {
        return (boolean) extras.getOrDefault(name, fallback);
    }

    public Intent setComponent(ComponentName component) {
        this.component = component;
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
