package os.opos.launcher;

/**
 * Copy shown by the pure layout policies. MainActivity loads each value from the string
 * resources at startup; the defaults match values/strings.xml so host tests read the same words.
 */
final class UiStrings {
    static volatile String tabAsk = "Ask";
    static volatile String tabNotes = "Notes";
    static volatile String tabInfo = "Info";
    static volatile String answering = "Answering";
    static volatile String whereComputer = "MacBook";
    static volatile String wherePhone = "phone";
    static volatile String secondsFormat = "%.1f s";
    static volatile String editionFormat = "%1$s · Phone + %2$s GPU edition";
    static volatile String ledgerDone = "Done";
    static volatile String ledgerWorking = "Working";
    static volatile String ledgerWarming = "Preparing model";
    static volatile String ledgerQueued = "Queued";
    static volatile String ledgerPaused = "Paused";
    static volatile String ledgerStopped = "Stopped";
    static volatile String ledgerFailed = "Failed";
    static volatile String accessibilitySecondsFormat = "%.1f seconds";
    static volatile String accessibilityWordFormat = "%d word";
    static volatile String accessibilityWordsFormat = "%d words";
    static volatile String notMeasured = "Not measured";

    private UiStrings() {}
}
