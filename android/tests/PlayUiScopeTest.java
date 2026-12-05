package os.opos.launcher;

public final class PlayUiScopeTest {
    public static void main(String[] args) {
        for (boolean play : new boolean[]{false, true}) {
            check(PlayUiScope.showsLane(play, "gpu"));
            for (String pane : new String[]{"g1", "g2", "g3"})
                check(PlayUiScope.showsLane(play, pane));
            for (String pane : new String[]{"phone", "m1", "m2", "m3", "m4"})
                check(PlayUiScope.showsLane(play, pane) == !play);
            check(PlayUiScope.showsRewrite(play) == !play);
        }
        System.out.println("PlayUiScopeTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
