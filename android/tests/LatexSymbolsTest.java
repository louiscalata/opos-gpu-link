package os.opos.launcher;

public final class LatexSymbolsTest {
    public static void main(String[] args) {
        // The answer seen on the Flip on 2026-11-30.
        equal("input \u2192 processing \u2192 output \u2192 storage.",
                LatexSymbols.clean("input $\\rightarrow$ processing $\\rightarrow$ output $\\rightarrow$ storage."));
        equal("4 \u00d7 4 cores", LatexSymbols.clean("4 $\\times$ 4 cores"));
        equal("x \u2264 10", LatexSymbols.clean("$x \\leq 10$"));
        equal("90\u00b0", LatexSymbols.clean("$90^\\circ$"));
        equal("about 3 GHz", LatexSymbols.clean("about $\\text{3 GHz}$"));
        equal("CPU \u2192 GPU", LatexSymbols.clean("CPU \\(\\to\\) GPU"));
        equal("A \u2192 B", LatexSymbols.clean("A \\rightarrow B"));
        equal("Zorblax in 1820.", LatexSymbols.clean("Zorblax in $1820$."));
        equal("about 3.5 GHz", LatexSymbols.clean("about $3.5$ GHz"));
        // A prose dollar sign does not pair with a later formula (Codex review, 2026-11-30).
        equal("The literal $ means money; next, \u2192 continue.",
                LatexSymbols.clean("The literal $ means money; next, $\\rightarrow$ continue."));
        equal("costs $5, then A \u2192 B", LatexSymbols.clean("costs $5, then A $\\to$ B"));
        // Left as written: money, untranslatable math, code, and plain text.
        equal("costs $5 or $10", LatexSymbols.clean("costs $5 or $10"));
        equal("$\\frac{a}{b}$", LatexSymbols.clean("$\\frac{a}{b}$"));
        equal("$x^2$ grows", LatexSymbols.clean("$x^2$ grows"));
        equal("`$\\rightarrow$`", LatexSymbols.clean("`$\\rightarrow$`"));
        equal("```\nprint('$\\\\to$')\n```\nA \u2192 B",
                LatexSymbols.clean("```\nprint('$\\\\to$')\n```\nA $\\to$ B"));
        equal("C:\\temp\\totals", LatexSymbols.clean("C:\\temp\\totals"));
        equal("plain answer", LatexSymbols.clean("plain answer"));
        equal(null, LatexSymbols.clean(null));
        // AnswerDisplay applies it after trimming the answer start.
        equal("A \u2192 B", AnswerDisplay.text("gpu", "\n A $\\rightarrow$ B"));
        System.out.println("LatexSymbolsTest: OK");
    }

    private static void equal(String expected, String actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(expected + " != " + actual);
        }
    }
}
