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

    private UiStrings() {}
}
