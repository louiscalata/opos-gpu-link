package android.content.pm;

import android.content.ComponentName;

public abstract class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;

    public static class NameNotFoundException extends Exception {}

    public abstract ServiceInfo getServiceInfo(ComponentName component, int flags)
            throws NameNotFoundException;
    public abstract PermissionInfo getPermissionInfo(String permission, int flags)
            throws NameNotFoundException;
}
