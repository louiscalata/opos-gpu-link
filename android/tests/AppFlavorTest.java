package os.opos.launcher;

/** The main sources are the sideload app; only the Play bundle build compiles a copy with the flag on. */
final class AppFlavorTest {
    public static void main(String[] args) {
        if (AppFlavor.PLAY) throw new AssertionError("app/src/main must build the sideload app");
        System.out.println("AppFlavorTest: OK");
    }
}
