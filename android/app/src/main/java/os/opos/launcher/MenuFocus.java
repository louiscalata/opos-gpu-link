package os.opos.launcher;

/** Which menu row should regain focus when the open menu is rebuilt in a new window. */
final class MenuFocus {
    private MenuFocus() {}

    /** The row TalkBack was on, else the row with input focus, else -1 for none. */
    static int childToRestore(boolean[] accessibilityFocused, boolean[] inputFocused) {
        for (int i = 0; i < accessibilityFocused.length; i++) {
            if (accessibilityFocused[i]) return i;
        }
        for (int i = 0; i < inputFocused.length; i++) {
            if (inputFocused[i]) return i;
        }
        return -1;
    }
}
