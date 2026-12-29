package os.opos.launcher;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Removes conservative chatbot wrapping from a rewrite while preserving source-like content.
 *
 * <p>Line endings are normalised to {@code \n}, and blank lines at the start and end are
 * dropped. Every other line is returned exactly as given, including indentation and
 * trailing spaces, so Markdown hard breaks survive. Then, in a loop:
 *
 * <ol>
 *   <li>The first remaining line is dropped if it is a preamble (rules below), at most
 *       {@value #MAX_PREAMBLE_LINES} times in total.</li>
 *   <li>If what remains is exactly one fenced block (an opening line of {@code ```} with an
 *       optional language tag, a closing line of {@code ```}, and no other fence line
 *       between them), the two fence lines are dropped, once. Unclosed fences and replies
 *       with more than one block are left alone.</li>
 * </ol>
 *
 * <p>So a preamble may sit before the fence, inside it, or both.
 *
 * <p>A line is a preamble only when all of these hold, compared case-insensitively with
 * {@link Locale#ROOT}:
 *
 * <ul>
 *   <li>it starts with a trigger phrase as whole words: "here is", "here's", "here are",
 *       "sure", "certainly", "of course", "okay" or "ok" ("Surely" and "Okayama" do not
 *       match);</li>
 *   <li>it is shorter than {@value #MAX_PREAMBLE_LENGTH} characters after trimming;</li>
 *   <li>it contains no digit;</li>
 *   <li>it has no colon except, optionally, as its last character, so "Here is the
 *       summary: the build passed." is content;</li>
 *   <li>and one of:
 *     <ul>
 *       <li>every word is filler ("Here is:", "Sure, here it is:", "Okay.");</li>
 *       <li>it ends with a colon and contains one of the words "summary", "rewrite",
 *           "version" or "tidied" ("Here is the summary of the meeting:");</li>
 *       <li>its last word, ignoring a final "." or "!", is one of those words ("Here is
 *           the rewrite").</li>
 *     </ul>
 *   </li>
 * </ul>
 *
 * <p>Headings such as "Here are the open questions:" or "Here's the plan:" are kept. Input
 * that is nothing but preamble returns an empty string. The rewrite caller treats that
 * empty result as a failed rewrite.
 */
final class RewritePostProcess {
    static final int MAX_PREAMBLE_LINES = 2;
    static final int MAX_PREAMBLE_LENGTH = 80;

    private static final Pattern TRIGGER =
            Pattern.compile("^(here is|here's|here are|sure|certainly|of course|okay|ok)\\b");
    private static final Pattern DIGIT = Pattern.compile("\\p{Nd}");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}']+");
    private static final Pattern FENCE_TAG = Pattern.compile("[A-Za-z0-9_+.#-]*");
    private static final Set<String> FILLER = new HashSet<>(Arrays.asList(
            "here", "here's", "is", "are", "it", "sure", "certainly", "of", "course",
            "okay", "ok", "you", "go"));
    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "summary", "rewrite", "version", "tidied"));

    private RewritePostProcess() {
    }

    static String clean(String raw, String sourceChunk) {
        if (raw == null) {
            return "";
        }
        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int start = 0;
        int end = lines.length;
        int removed = 0;
        boolean unfenced = false;
        while (true) {
            while (start < end && isBlank(lines[start])) {
                start++;
            }
            while (end > start && isBlank(lines[end - 1])) {
                end--;
            }
            if (removed < MAX_PREAMBLE_LINES && start < end
                    && isPreambleLine(lines[start], sourceChunk)) {
                start++;
                removed++;
            } else if (!unfenced && !startsWithFence(sourceChunk)
                    && isSingleFence(lines, start, end)) {
                start++;
                end--;
                unfenced = true;
            } else {
                break;
            }
        }
        String cleaned = String.join("\n", Arrays.copyOfRange(lines, start, end));
        return cleaned;
    }

    private static boolean startsWithFence(String source) {
        if (source == null) return false;
        String[] lines = source.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (String line : lines) {
            if (!isBlank(line)) return line.trim().startsWith("```");
        }
        return false;
    }

    private static boolean isBlank(String line) {
        return line.trim().isEmpty();
    }

    private static boolean isSingleFence(String[] lines, int start, int end) {
        if (end - start < 2) {
            return false;
        }
        String open = lines[start].trim();
        if (!open.startsWith("```") || !FENCE_TAG.matcher(open.substring(3)).matches()) {
            return false;
        }
        if (!"```".equals(lines[end - 1].trim())) {
            return false;
        }
        for (int i = start + 1; i < end - 1; i++) {
            if (lines[i].trim().startsWith("```")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isPreambleLine(String line, String sourceChunk) {
        String text = line.trim().replace('’', '\'').toLowerCase(Locale.ROOT);
        if (text.isEmpty()
                || text.length() >= MAX_PREAMBLE_LENGTH
                || DIGIT.matcher(text).find()
                || !TRIGGER.matcher(text).find()
                || (sourceChunk != null && sourceChunk.replace('’', '\'').toLowerCase(Locale.ROOT)
                        .contains(text))) {
            return false;
        }

        char last = text.charAt(text.length() - 1);
        boolean colon = last == ':';
        String body = colon || last == '.' || last == '!'
                ? text.substring(0, text.length() - 1)
                : text;
        if (!colon && last != '.' && last != '!' && (last == '?' || last == '\uFF1F')) {
            return false;
        }
        if (body.indexOf(':') >= 0) {
            return false;
        }

        String[] words = NON_WORD.split(body);
        if (FILLER.containsAll(Arrays.asList(words))) {
            return true;
        }
        if (colon) {
            for (String word : words) {
                if (KEYWORDS.contains(word)) {
                    return true;
                }
            }
            return false;
        }
        return KEYWORDS.contains(words[words.length - 1]);
    }
}
