package os.opos.launcher;

final class SummaryPostProcessTest {
    public static void main(String[] args) {
        check(SummaryPostProcess.clean(null).equals(""));
        check(SummaryPostProcess.clean("plain text").equals("plain text"));
        check(SummaryPostProcess.clean("```\nplain text\n```").equals("plain text"));
        check(SummaryPostProcess.clean("Here is:\ncontent").equals("content"));
        check(SummaryPostProcess.clean("Sure, here's a tidied version:\ncontent").equals("content"));
        check(SummaryPostProcess.clean("Here 2 is real content\nmore").equals("Here 2 is real content\nmore"));
        check(SummaryPostProcess.clean("Sure this is a very long sentence that keeps going past the eighty character mark so it should stay\nmore")
                .equals("Sure this is a very long sentence that keeps going past the eighty character mark so it should stay\nmore"));
        check(SummaryPostProcess.clean("Here is the rewrite\n\nSure, here's a tidied version:\ncontent").equals("content"));
        check(SummaryPostProcess.clean("```\nSure, here's a tidied version:\ncontent\n```").equals("content"));
        check(SummaryPostProcess.clean("  plain text  \n").equals("plain text"));

        System.out.println("SummaryPostProcessTest: OK");
    }

    private static void check(boolean condition) {
        if (!condition) {
            throw new AssertionError();
        }
    }

    private static void equal(int actual, int expected) {
        if (actual != expected) {
            throw new AssertionError();
        }
    }
}
