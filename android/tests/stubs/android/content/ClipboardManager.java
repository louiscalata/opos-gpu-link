package android.content;

public final class ClipboardManager {
    private ClipData primaryClip;

    public void setPrimaryClip(ClipData clip) { primaryClip = clip; }
    public ClipData getPrimaryClip() { return primaryClip; }
}
