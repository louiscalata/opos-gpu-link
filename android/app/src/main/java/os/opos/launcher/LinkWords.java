// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone service's screen words for snapshots (phone-service {@code opos.gpu_link}): model names,
 * model makers and the computer noun. Python's {@code re} matches Unicode digits and word characters,
 * so the patterns spell those out ({@code \p{Nd}}, {@code [\p{L}\p{N}_]}); Android's {@code Pattern}
 * refuses {@code UNICODE_CHARACTER_CLASS}. The Play app has no display-label mapping, so a saved label
 * shows as it is.
 * Pinned with the rest of the in-process link by {@code tools/gen_play_link_vectors.py}.
 */
final class LinkWords {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String WORD_START = "(?<![\\p{L}\\p{N}_])";
    private static final Pattern BOLT = Pattern.compile("(?<![a-z0-9])nemotron[-_. ]*3[._ ]5[-_. ]*bolt(?![a-z0-9])", FLAGS);
    private static final Pattern LFM2 = Pattern.compile("(?<![a-z0-9])lfm2(?:[-_ ](\\p{Nd}+(?:[._]\\p{Nd}+)?[bm]))?(?![a-z0-9]|\\.\\p{Nd})", FLAGS);
    private static final Pattern QWEN = Pattern.compile("(?<![a-z0-9])qwen[-_. ]*3[._ ]5[-_. ]*2b(?![a-z0-9])", FLAGS);
    private static final Pattern GRANITE = Pattern.compile("(?<![a-z0-9])granite[-_. ]*4[._ ]1[-_. ]*3b(?![a-z0-9])", FLAGS);
    private static final Pattern MACBOOK = Pattern.compile(WORD_START + "(?:MacBook|MBP(?![A-Za-z]))", FLAGS);
    private static final Pattern MAC = Pattern.compile(WORD_START + "(?:iMac|Mac(?:intosh|mini|Studio|Pro)?)(?![A-Za-z])", FLAGS);
    private static final String FALLBACK = " (fallback for ";
    static final String PLACEHOLDER_WHERE = "on the PC's GPU";

    private LinkWords() {}

    /** Python {@code str.pyStrip()}. */
    static String pyStrip(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && AnswerText.isSpace(text.charAt(start))) start++;
        while (end > start && AnswerText.isSpace(text.charAt(end - 1))) end--;
        return text.substring(start, end);
    }

    /** {@code display_model_name}. */
    static String modelName(String name) {
        if (name == null) return null;
        name = pyStrip(name);
        int split = name.indexOf(FALLBACK);
        if (split >= 0) {
            String shown = modelName(name.substring(0, split));
            String failed = name.substring(split + FALLBACK.length());
            if (!failed.endsWith(")")) return shown;
            return shown + FALLBACK + modelName(failed.substring(0, failed.length() - 1)) + ")";
        }
        if (BOLT.matcher(name).find()) return "Nemotron 3.5 Bolt";
        Matcher lfm = LFM2.matcher(name);
        if (lfm.find()) {
            String size = lfm.group(1);
            return size != null ? "LFM2 " + size.replace('_', '.').toUpperCase(Locale.ROOT) + " (baseline)"
                    : "LFM2 (baseline)";
        }
        if (QWEN.matcher(name).find()) return "Qwen3.5-2B";
        if (GRANITE.matcher(name).find()) return "Granite 4.1 3B";
        return name;
    }

    /** {@code display_model_maker}. */
    static String modelMaker(String name, String maker) {
        String primary = name == null ? null : servingModelName(name);
        String shown = modelName(primary);
        if ("Nemotron 3.5 Bolt".equals(shown)) return "NVIDIA";
        if (primary != null && LFM2.matcher(primary).find()) return "Liquid AI";
        if ("Qwen3.5-2B".equals(shown)) return "Qwen (Alibaba)";
        if ("Granite 4.1 3B".equals(shown)) return "IBM";
        if ("Qwen".equals(maker)) return "Qwen (Alibaba)";
        if ("IBM".equals(maker) || (primary != null && primary.toLowerCase(Locale.ROOT).contains("granite"))) {
            return "IBM";
        }
        return maker;
    }

    private static String servingModelName(String name) {
        String stripped = pyStrip(name);
        int split = stripped.indexOf(FALLBACK);
        return split >= 0 ? stripped.substring(0, split) : stripped;
    }

    /** {@code computer_noun}: "MacBook", "Mac", "PC", or "computer" when none is named. */
    static String computerNoun(String label) {
        if (label == null || pyStrip(label).isEmpty()) return "computer";
        if (MACBOOK.matcher(label).find()) return "MacBook";
        if (MAC.matcher(label).find()) return "Mac";
        return "PC";
    }

    /** {@code answer_noun}: the computer that wrote an answer, else the paired one. */
    static String answerNoun(String where, String pcLabel) {
        if (where != null && !pyStrip(where).isEmpty() && !pyStrip(where).equals(PLACEHOLDER_WHERE)) {
            return computerNoun(pyStrip(where));
        }
        return computerNoun(pcLabel);
    }

    /** {@code computer_title}. */
    static String computerTitle(String noun) {
        return noun.isEmpty() ? "Computer" : noun.substring(0, 1).toUpperCase(Locale.ROOT) + noun.substring(1);
    }
}
