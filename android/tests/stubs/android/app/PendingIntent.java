package android.app;

import android.content.Context;
import android.content.Intent;

public final class PendingIntent {
    public static final int FLAG_ONE_SHOT = 1 << 30;
    public static final int FLAG_MUTABLE = 1 << 25;

    public final Intent intent;
    public final int flags;
    public boolean cancelled;

    private PendingIntent(Intent intent, int flags) {
        this.intent = intent;
        this.flags = flags;
    }

    public static PendingIntent getBroadcast(Context context, int code, Intent intent, int flags) {
        return new PendingIntent(intent, flags);
    }

    public void cancel() {
        cancelled = true;
    }
}
