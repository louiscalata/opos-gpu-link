package os.opos.launcher;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shows the simple inline LaTeX that small models emit (for example {@code $\rightarrow$})
 * as plain symbols. Code blocks and inline code stay untouched, dollar amounts stay as
 * written, and any math the table cannot fully translate is left exactly as the model wrote it.
 */
final class LatexSymbols {
    private LatexSymbols() {}

    private static final Map<String, String> SYMBOLS = new HashMap<>();

    static {
        String[][] table = {
            {"rightarrow", "→"}, {"to", "→"}, {"longrightarrow", "→"},
            {"leftarrow", "←"}, {"gets", "←"}, {"longleftarrow", "←"},
            {"leftrightarrow", "↔"}, {"Rightarrow", "⇒"}, {"implies", "⇒"},
            {"Leftarrow", "⇐"}, {"Leftrightarrow", "⇔"}, {"iff", "⇔"},
            {"uparrow", "↑"}, {"downarrow", "↓"}, {"mapsto", "↦"},
            {"times", "×"}, {"cdot", "·"}, {"div", "÷"}, {"pm", "±"},
            {"le", "≤"}, {"leq", "≤"}, {"ge", "≥"}, {"geq", "≥"},
            {"ne", "≠"}, {"neq", "≠"}, {"approx", "≈"}, {"sim", "∼"},
            {"equiv", "≡"}, {"infty", "∞"}, {"circ", "°"}, {"degree", "°"},
            {"ldots", "…"}, {"dots", "…"}, {"cdots", "⋯"},
            {"alpha", "α"}, {"beta", "β"}, {"gamma", "γ"}, {"delta", "δ"},
            {"Delta", "Δ"}, {"epsilon", "ε"}, {"theta", "θ"}, {"lambda", "λ"},
            {"mu", "μ"}, {"pi", "π"}, {"sigma", "σ"}, {"Sigma", "Σ"},
            {"omega", "ω"}, {"Omega", "Ω"}, {"sqrt", "√"},
            {"in", "∈"}, {"forall", "∀"}, {"exists", "∃"}, {"partial", "∂"},
            {"sum", "∑"}, {"prod", "∏"},
        };
        for (String[] row : table) SYMBOLS.put(row[0], row[1]);
    }

    /** Commands that are safe to replace even outside math delimiters (never words). */
    private static final Pattern BARE = Pattern.compile(
            "\\\\(rightarrow|leftarrow|leftrightarrow|Rightarrow|Leftarrow|Leftrightarrow"
                    + "|longrightarrow|longleftarrow|times|cdot|approx|leq|geq|neq|infty|ldots)"
                    + "(?![A-Za-z])");
    private static final Pattern INLINE = Pattern.compile(
            // Open "$" only where math follows (a command, or a bare number before the close),
            // so a prose dollar sign cannot pair with a later formula.
            "\\$(?=[^$\\n]{0,80}?\\\\[A-Za-z]|\\s*\\d[\\d,.]*\\s*\\$)([^$\\n]{1,80}?)\\$"
                    + "|\\\\\\(([^\\n]{1,80}?)\\\\\\)");
    private static final Pattern NUMBER = Pattern.compile("\\s*\\d[\\d,.]*\\s*");
    private static final Pattern TEXT_WRAP = Pattern.compile(
            "\\\\(?:text|mathrm|textbf|mathbf|operatorname)\\{([^{}]*)\\}");
    private static final Pattern COMMAND = Pattern.compile("\\\\([A-Za-z]+)");

    static String clean(String value) {
        if (value == null || (value.indexOf('\\') < 0 && value.indexOf('$') < 0)) return value;
        StringBuilder out = new StringBuilder(value.length());
        boolean fenced = false;
        int lineStart = 0;
        while (lineStart < value.length()) {
            int newline = value.indexOf('\n', lineStart);
            int lineEnd = newline < 0 ? value.length() : newline + 1;
            String line = value.substring(lineStart, lineEnd);
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fenced = !fenced;
                out.append(line);
            } else if (fenced) {
                out.append(line);
            } else {
                out.append(cleanOutsideInlineCode(line));
            }
            lineStart = lineEnd;
        }
        return out.toString();
    }

    private static String cleanOutsideInlineCode(String line) {
        StringBuilder out = new StringBuilder(line.length());
        int at = 0;
        while (at < line.length()) {
            int tick = line.indexOf('`', at);
            if (tick < 0) {
                out.append(cleanPlain(line.substring(at)));
                break;
            }
            int close = line.indexOf('`', tick + 1);
            out.append(cleanPlain(line.substring(at, tick)));
            if (close < 0) {
                out.append(line.substring(tick));
                break;
            }
            out.append(line, tick, close + 1);
            at = close + 1;
        }
        return out.toString();
    }

    private static String cleanPlain(String text) {
        if (text.indexOf('\\') < 0 && text.indexOf('$') < 0) return text;
        Matcher inline = INLINE.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int at = 0;
        while (inline.find()) {
            String math = inline.group(1) != null ? inline.group(1) : inline.group(2);
            String converted = NUMBER.matcher(math).matches() ? math.trim()
                    : math.indexOf('\\') < 0 ? null : convert(math);
            out.append(text, at, inline.start());
            out.append(converted == null ? inline.group() : converted);
            at = inline.end();
        }
        out.append(text.substring(at));
        Matcher bare = BARE.matcher(out);
        StringBuilder result = new StringBuilder(out.length());
        int from = 0;
        while (bare.find()) {
            result.append(out, from, bare.start()).append(SYMBOLS.get(bare.group(1)));
            from = bare.end();
        }
        result.append(out, from, out.length());
        return result.toString();
    }

    /** Returns plain text for fully translatable math, or null to keep the original. */
    private static String convert(String math) {
        String text = TEXT_WRAP.matcher(math).replaceAll("$1");
        text = text.replace("^\\circ", "\\circ").replace("^{\\circ}", "\\circ");
        Matcher command = COMMAND.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int at = 0;
        while (command.find()) {
            String symbol = SYMBOLS.get(command.group(1));
            if (symbol == null) return null;
            out.append(text, at, command.start()).append(symbol);
            at = command.end();
            // "\to x" keeps one space; "\cdot\cdot" needs none.
        }
        out.append(text.substring(at));
        String plain = out.toString();
        if (plain.indexOf('{') >= 0 || plain.indexOf('}') >= 0 || plain.indexOf('\\') >= 0) {
            return null;
        }
        return plain.trim();
    }
}
