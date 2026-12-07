package android.content;

import android.content.res.Resources;

public class Context {
    private final Resources resources = new Resources();

    public Resources getResources() { return resources; }
    public String getString(int id) { return "Layout"; }
    public String getString(int id, Object... args) { return String.format(getString(id), args); }
    public <T> T getSystemService(Class<T> service) { return null; }
}
