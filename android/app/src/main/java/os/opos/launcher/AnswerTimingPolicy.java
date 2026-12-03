package os.opos.launcher;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Measures model-active time by subtracting recorded pause intervals from wall time. */
final class AnswerTimingPolicy {
    static final String DONE_UNMEASURED = "Done · time unmeasured";
    static final String WALL_WITH_PAUSE = "Total time includes cable pause";
    static final String LEGACY_WALL = "Saved time may include a cable pause";

    private final Set<String> interruptedIds = new HashSet<>();
    private final Map<String, Long> pauseMs = new HashMap<>();
    private final Map<String, Long> pauseStartedAt = new HashMap<>();
    /** IDs whose cable-only pause was confirmed by a later still-open snapshot. */
    private final Set<String> confirmedOpenAfterPause = new HashSet<>();

    void observe(String pane, String state, String id, Boolean cableConnected, long nowMs) {
        observe(pane, state, id, cableConnected, nowMs, null);
    }

    /**
     * {@code finishedAtMs} clamps a closing pause to the answer's finish when known.
     * A cable-only pause stays provisional until a later snapshot shows the same
     * answer still open; a Done snapshot that arrives first does not count as a pause.
     */
    void observe(String pane, String state, String id, Boolean cableConnected, long nowMs,
                 Long finishedAtMs) {
        if (id == null || id.isEmpty()) return;
        boolean terminal = "done".equals(state) || "failed".equals(state)
                || "cancelled".equals(state);
        boolean stillWaiting = "waiting".equals(state) || "queued".equals(state);
        boolean paused = PcPausePolicy.paused(pane, state, cableConnected)
                || (pauseStartedAt.containsKey(id) && stillWaiting);
        if (terminal) {
            Long started = pauseStartedAt.remove(id);
            if (started != null && confirmedOpenAfterPause.contains(id)) {
                long end = nowMs;
                if (finishedAtMs != null) end = Math.min(end, finishedAtMs);
                if (end > started) {
                    pauseMs.put(id, pauseMs.getOrDefault(id, 0L) + (end - started));
                }
            }
            // Phantom: unplug observed after the backend had already finished,
            // or a confirmed close whose finish stamp is not after the pause start.
            if (started != null && !pauseMs.containsKey(id)) {
                interruptedIds.remove(id);
            }
            confirmedOpenAfterPause.remove(id);
            return;
        }
        if (paused) {
            interruptedIds.add(id);
            if (!pauseStartedAt.containsKey(id)) {
                pauseStartedAt.put(id, nowMs);
            } else if (nowMs > pauseStartedAt.get(id)) {
                // Confirm only on a later observation, not the same tick or a replayed stamp.
                confirmedOpenAfterPause.add(id);
            }
            return;
        }
        Long started = pauseStartedAt.remove(id);
        if (started != null) {
            long added = Math.max(0, nowMs - started);
            pauseMs.put(id, pauseMs.getOrDefault(id, 0L) + added);
        }
        confirmedOpenAfterPause.remove(id);
    }

    boolean interrupted(String id) {
        return id != null && interruptedIds.contains(id);
    }

    boolean pauseMeasured(String id) {
        return id != null && (pauseMs.containsKey(id) || pauseStartedAt.containsKey(id));
    }

    long pauseMs(String id, long nowMs) {
        if (id == null) return 0;
        long total = pauseMs.getOrDefault(id, 0L);
        Long started = pauseStartedAt.get(id);
        if (started != null) total += Math.max(0, nowMs - started);
        return total;
    }

    Map<String, Long> pauseTotals() {
        return Collections.unmodifiableMap(pauseMs);
    }

    Map<String, Long> pauseStarts() {
        return Collections.unmodifiableMap(pauseStartedAt);
    }

    Set<String> interruptedAnswerIds() {
        return Collections.unmodifiableSet(interruptedIds);
    }

    void restore(Set<String> interrupted, Map<String, Long> totals, Map<String, Long> starts) {
        interruptedIds.clear();
        pauseMs.clear();
        pauseStartedAt.clear();
        if (interrupted != null) interruptedIds.addAll(interrupted);
        if (totals != null) {
            for (Map.Entry<String, Long> entry : totals.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isEmpty() && entry.getValue() != null) {
                    pauseMs.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (starts != null) {
            for (Map.Entry<String, Long> entry : starts.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isEmpty() && entry.getValue() != null) {
                    pauseStartedAt.put(entry.getKey(), entry.getValue());
                }
            }
        }
        // Restored in-flight pauses stay provisional. Confirming them here would
        // charge a phantom pause if the next snapshot is already Done (Activity
        // recreation after the first unplug observation). A later still-open
        // snapshot will confirm them again.
        confirmedOpenAfterPause.clear();
    }

    boolean retainAnswers(Set<String> current) {
        boolean changed = interruptedIds.retainAll(current);
        changed |= pauseMs.keySet().retainAll(current);
        changed |= pauseStartedAt.keySet().retainAll(current);
        changed |= confirmedOpenAfterPause.retainAll(current);
        return changed;
    }

    void clear() {
        interruptedIds.clear();
        pauseMs.clear();
        pauseStartedAt.clear();
        confirmedOpenAfterPause.clear();
    }

    static Long modelDuration(Long wallDurationMs, long pauseMs) {
        if (wallDurationMs == null) return null;
        return Math.max(0, wallDurationMs - Math.max(0, pauseMs));
    }

    static Long comparisonFinish(Long finishedAtMs) {
        return finishedAtMs;
    }

    static long archivedDuration(Long wallDurationMs, long pauseMs, boolean interrupted,
                                 boolean pauseMeasured) {
        Long measured = displayDuration(wallDurationMs, pauseMs, interrupted, pauseMeasured);
        return measured == null ? -1 : measured;
    }

    static Long displayDuration(Long wallDurationMs, long pauseMs, boolean interrupted,
                                boolean pauseMeasured) {
        if (interrupted && !pauseMeasured) return null;
        return modelDuration(wallDurationMs, pauseMs);
    }

    static String doneLabel(Long wallDurationMs, long pauseMs, boolean interrupted,
                            boolean pauseMeasured) {
        Long measured = displayDuration(wallDurationMs, pauseMs, interrupted, pauseMeasured);
        if (interrupted && !pauseMeasured) return DONE_UNMEASURED;
        return measured == null ? "Done"
                : "Done · " + NewspaperSummary.seconds(measured);
    }

    static String rowMarker(String visibleState, boolean interrupted, boolean pauseMeasured) {
        if (visibleState != null && visibleState.startsWith("Paused")) return "paused";
        if (interrupted && !pauseMeasured && visibleState != null && visibleState.startsWith("Done")) {
            return "unmeasured";
        }
        return null;
    }

    static String overallLabel(boolean pauseObserved) {
        return pauseObserved ? WALL_WITH_PAUSE : "";
    }

    static String legacyDoneLabel(String state, long wallDurationMs) {
        if (state == null || !state.startsWith("Done")) return state;
        return wallDurationMs < 0 ? "Done · saved time not available"
                : "Done · " + NewspaperSummary.seconds(wallDurationMs)
                + " (may include cable pause)";
    }
}
