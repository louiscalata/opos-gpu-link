package os.opos.launcher;

record ExpandedReaderPosition(String pane, String answerId, int scrollY,
                              boolean userScrolled, boolean following, boolean busInspector) {
    boolean matches(String currentAnswerId) {
        return PaneKeys.valid(pane) && answerId != null && !answerId.isEmpty()
                && answerId.equals(currentAnswerId);
    }

    int wantedScrollY(boolean streaming) {
        return streaming && following ? Integer.MAX_VALUE : Math.max(0, scrollY);
    }
}
