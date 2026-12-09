package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class AnswerBlocksPlanTest {
    public static void main(String[] args) {
        List<CodeBlocks.Part> empty = CodeBlocks.parts("", false, false);
        List<CodeBlocks.Part> prose = CodeBlocks.parts("Intro", false, false);
        List<CodeBlocks.Part> mixed = CodeBlocks.parts("Intro\n```\na\n```\nEnd", false, false);
        checkKeep(0, new boolean[0], empty);
        checkKeep(0, new boolean[0], mixed);
        checkKeep(0, new boolean[]{false}, empty);
        checkKeep(3, new boolean[]{false, true, false}, mixed);
        checkKeep(2, new boolean[]{false, true}, mixed);
        checkKeep(1, new boolean[]{false, true}, prose);
        checkKeep(0, new boolean[]{true, true, false}, mixed);
        checkKeep(1, new boolean[]{false, false, false}, mixed);

        int[] expected = {0, 20, 40, 100, 116, 132};
        int[] merged = AnswerBlocksPlan.mergeTops(
                new int[]{0, 40, 100}, new int[][]{{0, 20}, {0}, {0, 16, 32}});
        if (!Arrays.equals(expected, merged)) {
            throw new AssertionError("Expected " + Arrays.toString(expected) + ", got " + Arrays.toString(merged));
        }
        System.out.println("AnswerBlocksPlanTest: OK");
    }

    private static void checkKeep(int expected, boolean[] shownCode, List<CodeBlocks.Part> next) {
        int actual = AnswerBlocksPlan.keep(shownCode, next);
        if (expected != actual) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
