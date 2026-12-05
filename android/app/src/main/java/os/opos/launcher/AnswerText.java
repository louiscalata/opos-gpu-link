// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answer text rules from phone-service {@code opos.ai_answers}, for the Play build's in-app answer store.
 *
 * <p>The patterns spell out Python's {@code \s} and {@code \d} so the host JVM and Android's ICU regex
 * agree with Python without {@code UNICODE_CHARACTER_CLASS}. Lengths count code points, as Python does.
 */
final class AnswerText {
    static final int MAX_QUESTION_BYTES = 4096;
    static final int MAX_ANSWER_BYTES = 12288;

    /** Python {@code str.isspace()}: the characters its {@code \s} matches. */
    private static final String WS =
            "\\t\\n\\u000b\\u000c\\r\\u001c-\\u001f \\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029"
                    + "\\u202f\\u205f\\u3000";
    private static final String CLOSERS = "\"'\\u201d)\\]";
    private static final Pattern REQUEST_ID = Pattern.compile("[0-9a-f]{32}");
    /**
     * Python's {@code \d} set: Unicode category Nd as Python 3.12 and 3.13 see it (Unicode 15.0 and
     * 15.1 agree). Pinned here, not read from the platform, because Android API 29 and the JDK ship older
     * Unicode data. {@code tools/gen_answer_text_vectors.py} checks it against Python. Inclusive pairs.
     */
    static final int[] DIGIT_RANGES = {
            0x30, 0x39, 0x660, 0x669, 0x6f0, 0x6f9, 0x7c0, 0x7c9, 0x966, 0x96f, 0x9e6, 0x9ef, 0xa66, 0xa6f,
            0xae6, 0xaef, 0xb66, 0xb6f, 0xbe6, 0xbef, 0xc66, 0xc6f, 0xce6, 0xcef, 0xd66, 0xd6f, 0xde6, 0xdef,
            0xe50, 0xe59, 0xed0, 0xed9, 0xf20, 0xf29, 0x1040, 0x1049, 0x1090, 0x1099, 0x17e0, 0x17e9,
            0x1810, 0x1819, 0x1946, 0x194f, 0x19d0, 0x19d9, 0x1a80, 0x1a89, 0x1a90, 0x1a99, 0x1b50, 0x1b59,
            0x1bb0, 0x1bb9, 0x1c40, 0x1c49, 0x1c50, 0x1c59, 0xa620, 0xa629, 0xa8d0, 0xa8d9, 0xa900, 0xa909,
            0xa9d0, 0xa9d9, 0xa9f0, 0xa9f9, 0xaa50, 0xaa59, 0xabf0, 0xabf9, 0xff10, 0xff19, 0x104a0, 0x104a9,
            0x10d30, 0x10d39, 0x11066, 0x1106f, 0x110f0, 0x110f9, 0x11136, 0x1113f, 0x111d0, 0x111d9,
            0x112f0, 0x112f9, 0x11450, 0x11459, 0x114d0, 0x114d9, 0x11650, 0x11659, 0x116c0, 0x116c9,
            0x11730, 0x11739, 0x118e0, 0x118e9, 0x11950, 0x11959, 0x11c50, 0x11c59, 0x11d50, 0x11d59,
            0x11da0, 0x11da9, 0x11f50, 0x11f59, 0x16a60, 0x16a69, 0x16ac0, 0x16ac9, 0x16b50, 0x16b59,
            0x1d7ce, 0x1d7ff, 0x1e140, 0x1e149, 0x1e2f0, 0x1e2f9, 0x1e4f0, 0x1e4f9, 0x1e950, 0x1e959,
            0x1fbf0, 0x1fbf9
    };
    /** Python's {@code [.!?]+} sentence end; the one-digit-marker lookbehind is checked in code. */
    private static final Pattern SENTENCE_END = Pattern.compile(
            "([.!?]+)([" + CLOSERS + "]*)(?=[" + WS + "]+|\\z)");
    private static final String MARKER = "[*_]{0,3}(?:[0-9]{1,3}(?:\\.[0-9]{1,3}){0,3}"
            + "|(?=[IVX])X{0,3}(?:IX|IV|V?I{0,3})"
            + "|(?=[ivx])x{0,3}(?:ix|iv|v?i{0,3})"
            + "|[A-Za-z])[*_]{0,3}";
    private static final Pattern BARE_MARKER = Pattern.compile(
            "[#>*+\\-_\\u2022\\u2013\\u2014" + WS + "]*(?:" + MARKER + "\\.[*_]{0,3}[" + WS + "]+){0,3}"
                    + MARKER + "\\.[" + CLOSERS + "]{0,4}");
    private static final Pattern PLAIN_ANSWER = Pattern.compile("[ \\t]*(?:[0-9]{1,3}|[A-Za-z])\\.");
    private static final String SPACES = " \t\n\u000b\u000c\r\u001c\u001d\u001e\u001f\u0085\u00a0\u1680"
            + "\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000";

    private AnswerText() {}

    static boolean isDigit(int cp) {
        for (int i = 0; i < DIGIT_RANGES.length; i += 2) {
            if (cp < DIGIT_RANGES[i]) return false;
            if (cp <= DIGIT_RANGES[i + 1]) return true;
        }
        return false;
    }

    /**
     * Python's {@code (?<![ \n\t]\d)}: true when a space, newline or tab and then one digit come just
     * before {@code index}, so "2." in a list is not a sentence end.
     */
    private static boolean afterOneDigitMarker(String text, int index) {
        if (index == 0) return false;
        int digit = text.codePointBefore(index);
        if (!isDigit(digit)) return false;
        int before = index - Character.charCount(digit);
        if (before == 0) return false;
        char c = text.charAt(before - 1);
        return c == ' ' || c == '\n' || c == '\t';
    }

    static boolean isSpace(char c) {
        return SPACES.indexOf(c) >= 0;
    }

    /** Python {@code str.rstrip()}: the end index once trailing whitespace is dropped. */
    static int rstripEnd(String text, int end) {
        while (end > 0 && isSpace(text.charAt(end - 1))) end--;
        return end;
    }

    /** Strict UTF-8 with no Cc characters except newline and tab. */
    static boolean textOk(byte[] data) {
        if (data == null) return false;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!codePointOk(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean codePointOk(int cp) {
        if (cp < 0x10000 && Character.isSurrogate((char) cp)) return false;
        return Character.getType(cp) != Character.CONTROL || cp == '\n' || cp == '\t';
    }

    /** Drop refused characters, including lone surrogates; CRLF becomes LF. */
    static String clean(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (codePointOk(cp)) out.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    static boolean validRequestId(String value) {
        return value != null && REQUEST_ID.matcher(value).matches();
    }

    private static boolean fullMatch(Pattern pattern, String text, int start, int end) {
        Matcher m = pattern.matcher(text);
        m.region(start, end);
        return m.matches();
    }

    /** A plain final "A." or "42." right after a line ending in "?" or ":", with nothing after it. */
    private static boolean answersAQuestion(String text, int lineStart, int end, int textEnd) {
        if (end != textEnd || !fullMatch(PLAIN_ANSWER, text, lineStart, end)) return false;
        int index = lineStart - 1;
        while (index >= 0 && isSpace(text.charAt(index))) index--;
        return index >= 0 && (text.charAt(index) == '?' || text.charAt(index) == ':');
    }

    /** Text cut at the last complete sentence, or the original if none; used at a model's token cap. */
    static String completeSentences(String text) {
        if (text.isEmpty()) return text;
        int last = -1;
        int previous = 0;
        int lineStart = 0;
        boolean lineIsText = false;
        int textEnd = rstripEnd(text, text.length());
        Matcher match = SENTENCE_END.matcher(text);
        int from = 0;
        while (from <= text.length() && match.find(from)) {
            if (afterOneDigitMarker(text, match.start())) {
                // Python's lookbehind fails here, so its scan moves on one position, as find(start + 1) does.
                from = match.start() + 1;
                continue;
            }
            from = match.end();
            int newline = -1;
            for (int i = match.start() - 1; i >= previous; i--) {
                if (text.charAt(i) == '\n') {
                    newline = i;
                    break;
                }
            }
            if (newline >= 0) {
                lineStart = newline + 1;
                lineIsText = false;
            }
            previous = match.end();
            if (!lineIsText) {
                if (fullMatch(BARE_MARKER, text, lineStart, match.end())
                        && !answersAQuestion(text, lineStart, match.end(), textEnd)) {
                    continue;
                }
                lineIsText = true;
            }
            last = match.end();
        }
        if (last < 0) return text;
        String trimmed = text.substring(0, rstripEnd(text, last));
        if (trimmed.codePointCount(0, trimmed.length()) < 40 && text.codePointCount(0, text.length()) > 80) {
            return text;
        }
        return trimmed;
    }
}
