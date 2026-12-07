package os.opos.launcher;

import java.util.List;

final class AnswerBlocksPlan {
    private AnswerBlocksPlan() {}

    static int keep(boolean[] shownCode, List<CodeBlocks.Part> next) {
        int keep = 0;
        int end = Math.min(shownCode.length, next.size());
        while (keep < end && shownCode[keep] == next.get(keep).code) keep++;
        return keep;
    }

    static int[] mergeTops(int[] offsets, int[][] tops) {
        int count = 0;
        for (int[] lines : tops) count += lines.length;
        int[] merged = new int[count];
        int index = 0;
        for (int i = 0; i < tops.length; i++) {
            for (int top : tops[i]) merged[index++] = top + offsets[i];
        }
        return merged;
    }
}
