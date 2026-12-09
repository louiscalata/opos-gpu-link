package os.opos.launcher;

record ExpandedReaderPosition(String pane, String answerId, Anchor anchor,
                              boolean userScrolled, boolean following, boolean busInspector) {
    record Anchor(int sourceOffset, int viewportOffset) {}

    boolean matches(String currentAnswerId) {
        return PaneKeys.valid(pane) && answerId != null && !answerId.isEmpty()
                && answerId.equals(currentAnswerId);
    }

    boolean followsStream(boolean streaming) {
        return streaming && following;
    }
}
