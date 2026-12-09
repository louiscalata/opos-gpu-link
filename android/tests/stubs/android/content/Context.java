package android.content;

import android.content.res.Resources;
import android.content.pm.PackageManager;

public class Context {
    private final Resources resources = new Resources();

    public Resources getResources() { return resources; }
    public String getString(int id) { return "Layout"; }
    public String getString(int id, Object... args) { return String.format(getString(id), args); }
    public <T> T getSystemService(Class<T> service) { return null; }
    public PackageManager getPackageManager() { throw new UnsupportedOperationException(); }
    public int checkSelfPermission(String permission) { throw new UnsupportedOperationException(); }
    public ComponentName startService(Intent service) { throw new UnsupportedOperationException(); }
}
