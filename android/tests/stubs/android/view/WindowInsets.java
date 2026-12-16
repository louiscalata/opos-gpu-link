package android.view;

import android.graphics.Insets;

public class WindowInsets {
    public Insets getInsets(int types) { return Insets.of(0, 0, 0, 0); }
    public static final class Type {
        public static int systemBars() { return 1; }
        public static int displayCutout() { return 2; }
    }
}
