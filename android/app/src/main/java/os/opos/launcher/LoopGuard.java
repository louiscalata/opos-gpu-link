package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

final class LoopGuard {
    private static final int MAX_CHAIN = 8;
    private static final long DEADLINE_MS = 8_000;
    private static final long COOLDOWN_MS = 60_000;
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern WORD_BOUNDARY = Pattern.compile("[^\\p{L}\\p{N}]+");

    private LoopGuard() {}

    static String normalize(String text) {
        return text == null ? "" : SPACE.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }

    static boolean sameQuestion(String question, String earlier) {
        String normalized = normalize(question);
        return !normalized.isEmpty() && normalized.equals(normalize(earlier));
    }

    static boolean sameAnswer(String question, String parentQuestion, String answer, String previous) {
        if (sameQuestion(question, parentQuestion)) return false;
        String first = normalize(answer);
        String second = normalize(previous);
        return first.length() >= 200 && second.length() >= 200
                && (first.equals(second) || similar(words(first), words(second), 5, 90));
    }

    private static List<String> words(String text) {
        return Arrays.asList(WORD_BOUNDARY.split(text.replaceFirst("^[^\\p{L}\\p{N}]+", "")));
    }

    private static Set<List<String>> grams(List<String> words, int size) {
        Set<List<String>> grams = new HashSet<>();
        for (int i = 0; i + size <= words.size(); i++) grams.add(words.subList(i, i + size));
        return grams;
    }

    private static boolean similar(List<String> first, List<String> second, int size, int percent) {
        Set<List<String>> a = grams(first, size);
        Set<List<String>> b = grams(second, size);
        int common = 0;
        for (List<String> gram : a) {
            if (b.contains(gram)) common++;
        }
        return common > 0 && common * 100L >= (a.size() + b.size() - common) * (long) percent;
    }

    static List<HistoryStore.Issue> dedupeTurns(HistoryStore.Issue anchor,
                                               Map<String, HistoryStore.Issue> byId) {
        List<HistoryStore.Issue> chain = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        HistoryStore.Issue turn = anchor;
        while (turn != null && chain.size() < MAX_CHAIN && visited.add(turn.id)) {
            chain.add(turn);
            turn = byId.get(turn.parentId);
        }
        return chain;
    }

    static boolean acceptRewrite(String typed, String rewrite, String summary, List<String> earlier) {
        String normalized = normalize(rewrite);
        if (normalized.isEmpty() || bytes(rewrite) > 1024 || bytes(rewrite) + bytes(summary) > 4096
                || AnswerGuard.reason(rewrite) != null || AnswerGuard.reason(summary) != null
                || FollowUpPolicy.bareFollowUp(rewrite)) return false;
        List<String> tokens = words(normalized);
        for (String prior : earlier) {
            if (sameQuestion(typed, prior)) continue;
            List<String> priorTokens = words(normalize(prior));
            if (sameQuestion(rewrite, prior) || (tokens.size() >= 5 && priorTokens.size() >= 5
                    && similar(tokens, priorTokens, 1, 85))) return false;
        }
        return true;
    }

    private static int bytes(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }

    enum Stage { REWRITE, PACKED, PLAIN }

    static final class RewriteBreaker {
        private final LongSupplier clock;
        private int failures;
        private long openedAt;

        RewriteBreaker(LongSupplier clock) {
            this.clock = clock;
        }

        synchronized RewriteAttempt start(String requestId) {
            long now = clock.getAsLong();
            if (failures >= 2 && now - openedAt >= COOLDOWN_MS) failures = 0;
            return new RewriteAttempt(requestId, this, now, failures < 2);
        }

        private synchronized void record(boolean success) {
            if (failures >= 2) return;
            if (success) failures = 0;
            else if (++failures == 2) openedAt = clock.getAsLong();
        }
    }

    static final class RewriteAttempt {
        final String requestId;
        private final RewriteBreaker breaker;
        private final long startedAt;
        private Stage stage;
        private boolean accepted;

        private RewriteAttempt(String requestId, RewriteBreaker breaker, long startedAt,
                               boolean enabled) {
            this.requestId = requestId;
            this.breaker = breaker;
            this.startedAt = startedAt;
            stage = enabled ? Stage.REWRITE : Stage.PACKED;
        }

        synchronized Stage stage() {
            return stage;
        }

        long deadline() {
            return startedAt + DEADLINE_MS;
        }

        synchronized boolean canRewrite() {
            if (stage != Stage.REWRITE || accepted) return false;
            if (breaker.clock.getAsLong() - startedAt < DEADLINE_MS) return true;
            fallback();
            return false;
        }

        synchronized boolean complete(String typed, String rewrite, String summary, List<String> earlier) {
            if (!canRewrite()) return false;
            if (!acceptRewrite(typed, rewrite, summary, earlier)) {
                fallback();
                return false;
            }
            if (!canRewrite()) return false;
            accepted = true;
            breaker.record(true);
            return true;
        }

        synchronized void fallback() {
            if (stage != Stage.REWRITE || accepted) return;
            stage = Stage.PACKED;
            breaker.record(false);
        }

        synchronized void usePlain() {
            if (stage == Stage.PACKED) stage = Stage.PLAIN;
        }
    }
}
