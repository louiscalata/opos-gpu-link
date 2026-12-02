package os.opos.launcher;

/** The first-run welcome is for a phone that has never been used, not one with saved answers. */
final class WelcomePolicy {
    private WelcomePolicy() {}

    static boolean shouldShow(boolean freshLaunch, boolean alreadySeen, boolean hasAnswerHistory) {
        return freshLaunch && !alreadySeen && !hasAnswerHistory;
    }
}
