package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class NewspaperSummaryTest {
    public static void main(String[] args) {
        equal(0, NewspaperSummary.wordCount("  -  •  "));
        equal(3, NewspaperSummary.wordCount("First **bold** word"));
        equal(2, NewspaperSummary.wordCount("Hello,\nworld!"));
        equal("4.8 s", NewspaperSummary.seconds(4800));
        List<NewspaperSummary.Lane> lanes = Arrays.asList(
                new NewspaperSummary.Lane("MacBook", "one two three", "Done · 4.8 s", 4800L),
                new NewspaperSummary.Lane("Phone", "one", "Done · 1.6 s", 1600L),
                new NewspaperSummary.Lane("Qwen", "one two", "Done · 7.0 s", 7000L));
        equal("MacBook\u00a04.8\u00a0s\nPhone\u00a01.6\u00a0s\nQwen\u00a07.0\u00a0s",
                NewspaperSummary.timing(lanes));
        equal("PC\u00a0paused\nQwen2.5 1.5B\u00a0—\nGranite\u00a07.0\u00a0s",
                NewspaperSummary.timing(Arrays.asList(
                        new NewspaperSummary.Lane("PC", "partial", "Paused", null,
                                null, true, 1, true),
                        new NewspaperSummary.Lane("Qwen2.5 1.5B", "", "Not asked this time",
                                null, false),
                        new NewspaperSummary.Lane("Granite", "answer", "Done", 7000L))));
        String report = NewspaperSummary.report(lanes);
        // Dock rows: one character per unit of width. A row that fits stays whole; a wider lane
        // row drops its word count; a row still too wide breaks at a " · " join, never mid-value.
        String lane = "Nemotron 3.5 Bolt · 116 words · Done · 3.5 s";
        equal(lane, NewspaperSummary.dockReport(lane, lane.length(), String::length).text);
        equal("Nemotron 3.5 Bolt · Done · 3.5 s",
                NewspaperSummary.dockReport(lane, 40, String::length).text);
        equal("Nemotron 3.5 Bolt · Done\n3.5 s",
                NewspaperSummary.dockReport(lane, 26, String::length).text);
        equal("Fastest: Phone (1.6 s)\nSlowest: Qwen (7.0 s)\nLongest answer: MacBook (3 words)",
                NewspaperSummary.dockReport("Fastest: Phone (1.6 s) · Slowest: Qwen (7.0 s)"
                        + "\nLongest answer: MacBook (3 words)", 36, String::length).text);
        equal("", NewspaperSummary.dockReport("", 10, String::length).text);
        check(NewspaperSummary.dockReport("", 10, String::length).ranges.isEmpty());
        // A Stop keeps its neutral tone once the word count is dropped or the row breaks, and a
        // failed lane stays an error across all of its rows.
        NewspaperSummary.Dock stops = NewspaperSummary.dockReport(
                "Nemotron 3.5 Bolt · 12 words · Stopped\nQwen · 4 words · Failed", 30,
                String::length);
        equal("Nemotron 3.5 Bolt · Stopped\nQwen · 4 words · Failed", stops.text);
        equal(2, stops.ranges.size());
        check(!stops.ranges.get(0).error);
        check(stops.ranges.get(1).error);
        equal(28, stops.ranges.get(1).start);
        equal(stops.text.length(), stops.ranges.get(1).end);
        NewspaperSummary.Dock split = NewspaperSummary.dockReport(
                "Nemotron 3.5 Bolt · 12 words · Stopped\nQwen · 4 words · Failed", 20,
                String::length);
        equal("Nemotron 3.5 Bolt\nStopped\nQwen · Failed", split.text);
        check(!split.ranges.get(0).error);
        equal("Nemotron 3.5 Bolt\nStopped",
                split.text.substring(split.ranges.get(0).start, split.ranges.get(0).end));
        check(split.ranges.get(1).error);
        equal("Qwen · Failed",
                split.text.substring(split.ranges.get(1).start, split.ranges.get(1).end));
        contains(report, "MacBook · 3 words · Done · 4.8 s");
        contains(report, "Fastest: Phone (1.6 s) · Slowest: Qwen (7.0 s)");
        contains(report, "Longest answer: MacBook (3 words)");
        contains(report, "Phone finished first by 3.2 s");
        String partial = NewspaperSummary.report(Arrays.asList(
                lanes.get(0), new NewspaperSummary.Lane("Phone", "one", "Streaming…", null)));
        contains(partial, "Phone · 1 word · Working...");
        contains(partial, "Fastest: MacBook");
        check(!partial.contains("so far"));
        check(!partial.contains("finished first by"));
        String othersWaiting = NewspaperSummary.report(Arrays.asList(
                lanes.get(0), lanes.get(1),
                new NewspaperSummary.Lane("Qwen", "", "Waiting for its turn…", null)));
        contains(othersWaiting, "Phone finished first by 3.2 s");
        String retried = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("PC", "old", "Done · 4.8 s",
                        4800L, 5000L, true),
                new NewspaperSummary.Lane("Phone", "new", "Done · 1.0 s",
                        1000L, 12000L, true),
                new NewspaperSummary.Lane("Qwen", "later", "Done · 2.0 s",
                        2000L, 15000L, true)));
        contains(retried, "PC finished first by 7.0 s");
        contains(retried, "Fastest: Phone (1.0 s)");
        String unasked = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("PC", "one two", "Done · 2.0 s", 2000L),
                new NewspaperSummary.Lane("Phone", "", "Not asked this time", null, false),
                new NewspaperSummary.Lane("Qwen", "", "Ready", null, false)));
        contains(unasked, "Fastest: PC (2.0 s)");
        check(!unasked.contains("Slowest"));
        check(!unasked.contains("finished first by"));
        NewspaperSummary.Lane pausedPc = new NewspaperSummary.Lane("PC", "partial",
                "Paused — will continue when the PC is back", null, null,
                true, 1, true, "paused");
        NewspaperSummary.Lane phoneDuringPause = new NewspaperSummary.Lane("Phone", "answer",
                "Done · 1.0 s", 1000L, 1500L, true);
        equal("PC\u00a0paused\nPhone\u00a01.0\u00a0s", NewspaperSummary.timing(
                Arrays.asList(pausedPc, phoneDuringPause)));
        String duringPause = NewspaperSummary.report(
                Arrays.asList(pausedPc, phoneDuringPause));
        contains(duringPause, "Fastest: Phone (1.0 s)");
        check(!duringPause.contains("finished first by"));
        // After Stop (or a failed lane) nothing is still running, so nothing is "so far".
        String stopped = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("MacBook", "one two three", "Done · 9.4 s", 9400L),
                new NewspaperSummary.Lane("Phone", "one", "Done · 108.1 s", 108100L),
                new NewspaperSummary.Lane("SmolLM2 1.7B", "one two", "Stopped", null),
                new NewspaperSummary.Lane("Granite", "", "Stopped", null)));
        contains(stopped, "Fastest: MacBook (9.4 s) · Slowest: Phone (108.1 s)");
        contains(stopped, "Longest answer: MacBook (3 words)");
        check(!stopped.contains("so far"));
        check(!NewspaperSummary.stillGoing(new NewspaperSummary.Lane(
                "MacBook", "answer", "Stopped · 1.2 s", null)));
        String failed = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("MacBook", "one two", "Done · 10.1 s", 10100L),
                new NewspaperSummary.Lane("Qwen", "", "Could not finish on this phone. Try again.", null)));
        contains(failed, "Fastest: MacBook (10.1 s)");
        check(!failed.contains("so far"));
        String stillWaiting = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("MacBook", "one two", "Done · 10.1 s", 10100L),
                new NewspaperSummary.Lane("Qwen", "", "Stopped", null),
                new NewspaperSummary.Lane("Granite", "", "Waiting for its turn…", null)));
        contains(stillWaiting, "Fastest: MacBook (10.1 s)");
        // Fail closed on in-progress states the caller did not flag as pending.
        NewspaperSummary.Lane doneA = new NewspaperSummary.Lane("MacBook", "one two three",
                "Done · 2.0 s", 2000L, 2000L, true, 3, false);
        NewspaperSummary.Lane doneB = new NewspaperSummary.Lane("Phone", "one",
                "Done · 8.0 s", 8000L, 8000L, true, 1, false);
        for (String going : new String[] {"Loading…", "Retrying…", "Retrying… (2/3)",
                "Loading... 45%", "Queued", "Paused — will continue when the MacBook is back"}) {
            String goingReport = NewspaperSummary.report(Arrays.asList(doneA, doneB,
                    new NewspaperSummary.Lane("Qwen", "", going, null, null, true, 0, false)));
            contains(goingReport, "Fastest: MacBook (2.0 s) · Slowest: Phone (8.0 s)");
            contains(goingReport, "Longest answer: MacBook (3 words)");
            check(!goingReport.contains("so far"));
        }
        // Explicit pending wins even on a terminal-looking state.
        contains(NewspaperSummary.report(Arrays.asList(doneA, doneB,
                new NewspaperSummary.Lane("Qwen", "", "Stopped", null, null, true, 0, true))),
                "Fastest:");
        // Settled with the production constructor: all three labels drop "so far".
        String settledFull = NewspaperSummary.report(Arrays.asList(doneA, doneB,
                new NewspaperSummary.Lane("Qwen", "one", "Stopped", null, null, true, 1, false)));
        contains(settledFull, "Fastest: MacBook (2.0 s) · Slowest: Phone (8.0 s)");
        contains(settledFull, "Longest answer: MacBook (3 words)");
        check(!settledFull.contains("so far"));
        // A timed lane that went back to an in-progress state is still going.
        contains(NewspaperSummary.report(Arrays.asList(doneA, doneB,
                new NewspaperSummary.Lane("Qwen", "one", "Retrying…", 4000L, 4000L, true, 1,
                        false))), "Fastest:");
        // Stopped and failed lanes with a recorded time are settled.
        String endedTimed = NewspaperSummary.report(Arrays.asList(doneA, doneB,
                new NewspaperSummary.Lane("Qwen", "one", "Stopped early. Here is what it wrote.",
                        5000L, 5000L, true, 1, false),
                new NewspaperSummary.Lane("LFM", "", "Could not finish on this phone. Try again.",
                        6000L, 6000L, true, 0, false)));
        check(!endedTimed.contains("so far"));
        // An excluded lane never holds "so far".
        check(!NewspaperSummary.report(Arrays.asList(doneA, doneB,
                new NewspaperSummary.Lane("Qwen", "", "Loading…", null, null, false, 0, false)))
                .contains("so far"));
        // All lanes stopped or failed: no ranking lines, no crash.
        String allEnded = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("Qwen", "", "Stopped", null, null, true, 0, false),
                new NewspaperSummary.Lane("LFM", "", "Could not finish on this phone. Try again.",
                        null, null, true, 0, false)));
        check(!allEnded.contains("so far") && !allEnded.contains("Fastest")
                && !allEnded.contains("Finish order unavailable"));
        NewspaperSummary.Lane resumedPc = new NewspaperSummary.Lane("PC", "partial finished",
                "Done · time unmeasured", null, null, true, 2, false, "unmeasured");
        equal("PC\u00a0unmeasured\nPhone\u00a01.0\u00a0s", NewspaperSummary.timing(
                Arrays.asList(resumedPc, phoneDuringPause)));
        equal("Long lane label\u00a03.3\u00a0s",
                NewspaperSummary.timingRow("Long lane label", "3.3 s"));
        equal("Lane wall elapsed · pause history unknown\nPC\u00a02.0\u00a0s",
                NewspaperSummary.timingForDisplay(
                        "Lane wall elapsed · pause history unknown\nPC  2.0 s"));
        String afterResume = NewspaperSummary.report(
                Arrays.asList(resumedPc, phoneDuringPause));
        contains(afterResume, "Fastest: Phone (1.0 s)");
        check(!afterResume.contains("Slowest"));
        contains(afterResume, "Finish order unavailable");
        check(!afterResume.contains("Fastest: PC"));
        check(!afterResume.contains("Slowest: PC"));
        check(!afterResume.contains("finished first by"));
        // While the PC is paused only the phone has a time; it must not be both ends.
        check(!duringPause.contains("Slowest"));
        NewspaperSummary.Lane tieA = new NewspaperSummary.Lane("PC", "a b",
                "Done · 2.00 s", 2000L, 2000L, true);
        NewspaperSummary.Lane tieB = new NewspaperSummary.Lane("Phone", "a b",
                "Done · 2.02 s", 2020L, 2020L, true);
        String tie = NewspaperSummary.report(Arrays.asList(tieA, tieB));
        contains(tie, "PC and Phone finished together");
        check(!tie.contains("finished first by 0.0 s"));
        contains(tie, "Fastest: PC (2.0 s) · Slowest: Phone (2.0 s)");
        String exact = NewspaperSummary.report(Arrays.asList(
                new NewspaperSummary.Lane("PC", "a", "Done · 2.0 s", 2000L, 2000L, true),
                new NewspaperSummary.Lane("Phone", "b", "Done · 2.0 s", 2000L, 2000L, true)));
        contains(exact, "Fastest: PC (2.0 s) · Slowest: Phone (2.0 s)");
        // The finish margin is wall time; after a cable pull it must say so, because the
        // lane's own Done time has the pause taken out (live: PC 11.1 s, Phone 87.1 s,
        // "PC finished first by 49.9 s").
        NewspaperSummary.Lane pausedPcDone = new NewspaperSummary.Lane("PC", "a b c",
                "Done · 11.1 s", 11100L, 37200L, true, 3, false, null, true);
        NewspaperSummary.Lane phoneDone = new NewspaperSummary.Lane("Phone", "a b",
                "Done · 87.1 s", 87100L, 87100L, true, 2, false, null, false);
        String pausedReport = NewspaperSummary.report(Arrays.asList(pausedPcDone, phoneDone));
        contains(pausedReport, "Fastest: PC (11.1 s)");
        contains(pausedReport, "PC finished first by 49.9 s · includes pause");
        NewspaperSummary.Lane cleanPcDone = new NewspaperSummary.Lane("PC", "a b c",
                "Done · 11.1 s", 11100L, 11100L, true, 3, false, null);
        String cleanReport = NewspaperSummary.report(Arrays.asList(cleanPcDone, phoneDone));
        contains(cleanReport, "PC finished first by 76.0 s");
        check(!cleanReport.contains("includes pause"));
        // Timing card total after an app restart: last finish stamp minus the question start.
        long start = 221_000_000L;
        equal(305400L, NewspaperSummary.totalFromFinishes(Arrays.asList(
                new NewspaperSummary.Lane("PC", "a", "Done · 7.0 s", 7000L, start + 7000L, true),
                new NewspaperSummary.Lane("Granite", "b", "Done · 305.4 s", 305400L, start + 305400L, true),
                new NewspaperSummary.Lane("Qwen", "", "Not asked this time", null, false)), start));
        check(NewspaperSummary.totalFromFinishes(Arrays.asList(
                new NewspaperSummary.Lane("PC", "a", "Done", null, null, true)), start) == null);
        check(NewspaperSummary.totalFromFinishes(Arrays.asList(
                new NewspaperSummary.Lane("PC", "a", "Done", 7000L, 7000L, true)), 0) == null);
        // A lane with no time yet names its live state, matching its card.
        equal("working", NewspaperSummary.pendingWord("Streaming…"));
        equal("working", NewspaperSummary.pendingWord("Thinking…"));
        equal("paused", NewspaperSummary.pendingWord("Paused — will continue when the MacBook is back"));
        equal("queued", NewspaperSummary.pendingWord("Waiting for its turn…"));
        equal("retrying", NewspaperSummary.pendingWord("Retrying… (2/3)"));
        equal("queued", NewspaperSummary.pendingWord("Queued"));
        equal("waiting", NewspaperSummary.pendingWord("Loading… 45%"));
        equal("waiting", NewspaperSummary.pendingWord(null));
        equal("MacBook\u00a028.4\u00a0s\nPhone\u00a0working\nNemotron Mini 4B\u00a0queued",
                NewspaperSummary.timing(Arrays.asList(
                        new NewspaperSummary.Lane("MacBook", "a", "Done · 28.4 s", 28400L),
                        new NewspaperSummary.Lane("Phone", "b c", "Streaming…", null),
                        new NewspaperSummary.Lane("Nemotron Mini 4B", "", "Waiting for its turn…", null))));
        System.out.println("NewspaperSummaryTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void contains(String text, String expected) {
        if (!text.contains(expected)) throw new AssertionError("Missing " + expected + " in " + text);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
