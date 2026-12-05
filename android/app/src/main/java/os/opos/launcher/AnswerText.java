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
    /** A one-digit list marker ("2.") is not a sentence end; "2025." still is. */
    private static final Pattern SENTENCE_END = Pattern.compile(
            "(?<![ \\n\\t]\\p{Nd})([.!?]+)([" + CLOSERS + "]*)(?=[" + WS + "]+|\\z)");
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
        while (match.find()) {
            int newline = text.lastIndexOf('\n', match.start() - 1);
            if (newline >= previous) {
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
