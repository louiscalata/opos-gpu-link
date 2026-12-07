package android.os;

public final class Handler {
    public Handler(Looper looper) {}
    public void removeCallbacks(Runnable action) {}
    public boolean postDelayed(Runnable action, long delayMillis) { return true; }
}
