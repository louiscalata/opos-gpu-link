package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class HistoryRefreshTest {
    public static void main(String[] args) {
        HistoryStore.Lane phoneThen = new HistoryStore.Lane("phone", "This phone", "Nemotron Mini 4B · NVIDIA",
                "on this phone", "Done · 1.2 s", "Then phone answer", 1200);
        HistoryStore.Lane gpuThen = new HistoryStore.Lane("gpu", "Nemotron 3.5 Bolt", "NVIDIA",
                "over USB", "Failed", "Then GPU failed", 800);
        HistoryStore.Issue original = new HistoryStore.Issue("100", 100,
                "Why do GPUs help with AI?", "Phone 1.2 s\nComputer 0.8 s", "1.2 s",
                Arrays.asList(phoneThen, gpuThen));
        HistoryStore.Lane phoneNow = new HistoryStore.Lane("phone", "Qwen3.5-2B", "Qwen (Alibaba)",
                "on this phone", "Done · 1.0 s", "Now phone answer", 1000);
        HistoryStore.Lane extraNow = new HistoryStore.Lane("m1", "Nemotron Mini 4B", "NVIDIA",
                "on this phone", "Stuck — Retry", "Now stuck", 5000);
        HistoryStore.Issue refresh = new HistoryStore.Issue("200", 200,
                "Why do GPUs help with AI?", "Phone 1.0 s", "1.0 s",
                Arrays.asList(phoneNow, extraNow), false, "100");

        List<HistoryStore.Issue> issues = Arrays.asList(refresh, original);
        equal("100", HistoryRefresh.open(issues, "100").id);
        equal("200", HistoryRefresh.open(issues, "200").id);
        check(HistoryRefresh.open(issues, "999") == null);
        check(HistoryRefresh.open(issues, "") == null);
        check(HistoryRefresh.open(null, "100") == null);

        equal("Why do GPUs help with AI?", HistoryRefresh.payload(original));
        equal("Why do GPUs help with AI?", HistoryRefresh.payload(refresh));
        check(HistoryRefresh.canRefresh(original));
        HistoryStore.Issue bare = new HistoryStore.Issue("300", 300, "again",
                "", "", Arrays.asList(phoneThen));
        equal("", HistoryRefresh.payload(bare));
        check(!HistoryRefresh.canRefresh(bare));
        HistoryStore.Issue retryWord = new HistoryStore.Issue("301", 301, "  Try again.  ",
                "", "", Arrays.asList(phoneThen));
        equal("", HistoryRefresh.payload(retryWord));

        equal("100", HistoryRefresh.rootId(original));
        equal("100", HistoryRefresh.rootId(refresh));
        check(HistoryRefresh.linked(original, refresh));
        check(!HistoryRefresh.linked(original, original));
        check(!HistoryRefresh.linked(original, bare));
        check(HistoryRefresh.originalPreserved(original, original));
        equal("100", HistoryRefresh.originalOf(issues, refresh).id);
        equal("200", HistoryRefresh.latestRefresh(issues, original).id);

        List<HistoryRefresh.LaneCompare> rows = HistoryRefresh.compare(original, refresh);
        equal(3, rows.size());
        equal("phone", rows.get(0).pane);
        check(rows.get(0).presentThen && rows.get(0).presentNow);
        equal("Nemotron Mini 4B", rows.get(0).thenLabel);
        equal("Qwen3.5-2B", rows.get(0).nowLabel);
        equal("NVIDIA", HistoryDisplay.maker(phoneThen));
        equal("Qwen (Alibaba)", HistoryDisplay.maker(phoneNow));
        equal(UiPalette.Tone.OK, rows.get(0).thenTone);
        equal(UiPalette.Tone.OK, rows.get(0).nowTone);
        equal("Now phone answer", rows.get(0).nowText);
        equal("gpu", rows.get(1).pane);
        check(rows.get(1).presentThen && !rows.get(1).presentNow);
        equal("Nemotron 3.5 Bolt", rows.get(1).thenLabel);
        equal("", rows.get(1).nowLabel);
        equal(UiPalette.Tone.ERROR, rows.get(1).thenTone);
        equal("m1", rows.get(2).pane);
        check(!rows.get(2).presentThen && rows.get(2).presentNow);
        equal("", rows.get(2).thenLabel);
        equal("Nemotron Mini 4B", rows.get(2).nowLabel);
        equal(UiPalette.Tone.ERROR, rows.get(2).nowTone);
        HistoryStore.Lane unnamed = new HistoryStore.Lane("phone", "", "",
                "on this phone", "Done", "Older answer", 0);
        HistoryStore.Issue unnamedOriginal = original.withLanes(Arrays.asList(unnamed));
        List<HistoryRefresh.LaneCompare> unnamedRows = HistoryRefresh.compare(
                unnamedOriginal, refresh);
        equal("Phone model", unnamedRows.get(0).thenLabel);
        equal("Qwen3.5-2B", unnamedRows.get(0).nowLabel);
        HistoryStore.Lane oldPhoneNow = new HistoryStore.Lane("phone", "This phone",
                "Qwen3.5-2B · Qwen (Alibaba)", "on this phone", "Done", "Older refresh", 0);
        List<HistoryRefresh.LaneCompare> oldRows = HistoryRefresh.compare(original,
                refresh.withLanes(Arrays.asList(oldPhoneNow)));
        equal("Nemotron Mini 4B", oldRows.get(0).thenLabel);
        equal("Qwen3.5-2B", oldRows.get(0).nowLabel);
        equal("Qwen (Alibaba)", HistoryDisplay.maker(oldPhoneNow));

        HistoryStore.Lane macLabel = new HistoryStore.Lane("gpu", " PC GPU ", "",
                "M5 Pro MacBook Pro", "Done", "Mac answer", 0);
        equal("MacBook GPU", HistoryDisplay.label(macLabel));
        equal("Computer GPU", HistoryDisplay.label(new HistoryStore.Lane("gpu", "PC GPU", "",
                "over USB", "Done", "answer", 0)));
        equal("MacBook GPU  1.0 s", HistoryDisplay.timing(new HistoryStore.Issue("400", 400,
                "Why?", "PC  1.0 s", "1.0 s", Arrays.asList(macLabel))));
        equal("MacBook GPU\u00a01.0\u00a0s", HistoryDisplay.timing(new HistoryStore.Issue("401", 401,
                "Why?", " PC GPU \u00a01.0\u00a0s", "1.0 s", Arrays.asList(macLabel))));
        equal("LFM2 1.2B (baseline)", HistoryDisplay.label(new HistoryStore.Lane("m3",
                " LFM2 1.2B ", "Liquid AI", "on this phone", "Done", "answer", 0)));
        HistoryStore.Lane baseline = new HistoryStore.Lane("m3", "LFM2 1.2B", "Liquid AI",
                "on this phone", "Done", "answer", 0);
        equal("Nemotron Mini 4B\u00a01.2\u00a0s\nLFM2 1.2B (baseline)  2.0 s",
                HistoryDisplay.timing(new HistoryStore.Issue("402", 402, "Why?",
                        "This phone\u00a01.2\u00a0s\nLFM2 1.2B  2.0 s", "2.0 s",
                        Arrays.asList(phoneThen, baseline))));
        equal("Nemotron 3.5 Bolt 2.0 s · Nemotron Mini 4B 1.2 s",
                HistoryDisplay.timing(new HistoryStore.Issue("403", 403, "Why?",
                        "PC 2.0 s · Phone 1.2 s", "2.0 s",
                        Arrays.asList(gpuThen, phoneThen))));
        equal("Nemotron 3.5 Bolt\u00a02.0\u00a0s\nNemotron Mini 4B\u00a01.2\u00a0s",
                HistoryDisplay.timing(new HistoryStore.Issue("404", 404, "Why?",
                        "PC\u00a02.0\u00a0s\nPhone\u00a01.2\u00a0s", "2.0 s",
                        Arrays.asList(gpuThen, phoneThen))));
        equal("Phone model 1\u00a01.0\u00a0s\nNemotron Mini 4B\u00a01.2\u00a0s",
                HistoryDisplay.timing(new HistoryStore.Issue("405", 405, "Why?",
                        "Phone model 1\u00a01.0\u00a0s\nPhone\u00a01.2\u00a0s", "1.2 s",
                        Arrays.asList(new HistoryStore.Lane("m1", "", "", "on this phone",
                                "Done", "answer", 1000), phoneThen))));
        equal("Phone model", HistoryDisplay.label(new HistoryStore.Lane("phone", "   ",
                "", "on this phone", "Done", "answer", 0)));
        equal("Phone model 3 (baseline)", HistoryDisplay.label(new HistoryStore.Lane("m3", " ",
                "", "on this phone", "Done", "answer", 0)));
        equal("", HistoryDisplay.label(null));

        Map<String, String> values = new HashMap<>();
        HistoryStore store = new HistoryStore(new HistoryStore.Store() {
            public String get(String key) { return values.get(key); }
            public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        });
        store.upsert(original);
        String beforeQuestion = store.list().get(0).question;
        store.upsert(refresh);
        List<HistoryStore.Issue> saved = store.list();
        equal(2, saved.size());
        HistoryStore.Issue savedOriginal = HistoryRefresh.open(saved, "100");
        HistoryStore.Issue savedRefresh = HistoryRefresh.open(saved, "200");
        equal(beforeQuestion, savedOriginal.question);
        check(HistoryRefresh.originalPreserved(original, savedOriginal));
        check(HistoryRefresh.linked(savedOriginal, savedRefresh));
        List<HistoryRefresh.LaneCompare> savedRows = HistoryRefresh.compare(savedOriginal, savedRefresh);
        equal("Nemotron Mini 4B", savedRows.get(0).thenLabel);
        equal("Qwen3.5-2B", savedRows.get(0).nowLabel);
        equal("This phone", savedOriginal.lanes.get(0).label);
        equal("Qwen3.5-2B", savedRefresh.lanes.get(0).label);
        equal("100", savedRefresh.sourceId);
        equal("Why do GPUs help with AI?", HistoryRefresh.payload(savedRefresh));

        // Version 4 follow-up with parent 100 and only the display question saved.
        values.put("history_issue_v1_406", "AAAABAAAAAM0MDYAAAAAAAABlgAAACNXaGF0IGNvdW50cnkgaXM"
                + "gdGhlIHNlY29uZCBzdG9wIGluPwAAAAAAAAAAAQAAAAAAAAAAAAAAAAExAAAAAzEwMA==");
        HistoryStore.Issue oldFollowUp = store.read("406");
        equal("What country is the second stop in?", oldFollowUp.question);
        equal("", HistoryRefresh.payload(oldFollowUp));
        check(!HistoryRefresh.canRefresh(oldFollowUp));

        HistoryStore.Lane itinerary = phoneThen.withText("The first stop is Bergen and the second is Oslo.");
        HistoryStore.Issue anchor = new HistoryStore.Issue("500", 500, "Plan two stops.",
                "", "", List.of(itinerary));
        String typed = oldFollowUp.question;
        String submitted = FollowUpContext.pack(typed, FollowUpContext.Source.CHAIN, anchor,
                "phone", List.of(anchor), "1", List.of());
        check(submitted.contains("Oslo"));
        store.archive(new HistoryStore.Issue("501", 501, typed, "", "", List.of(phoneThen),
                false, "", "1", anchor.id, submitted), true, false);

        HistoryStore.Issue savedFollowUp = store.read("501");
        equal(typed, savedFollowUp.question);
        equal(anchor.id, savedFollowUp.parentId);
        check(HistoryRefresh.canRefresh(savedFollowUp));
        String payload = HistoryRefresh.payload(savedFollowUp);
        equal(submitted, payload);
        FollowUpSubmission replay = HistoryRefresh.followUp(savedFollowUp);
        equal(typed, replay.display(payload));
        equal(anchor.id, replay.parentId());
        equal(submitted, AskRequestBody.build(payload, replay, List.of("phone"), 0, "",
                null).get("question"));

        store.upsert(new HistoryStore.Issue("502", 502, replay.typed(), "", "", List.of(phoneNow),
                false, HistoryRefresh.rootId(savedFollowUp), "1", replay.parentId(), replay.submittedWire()));
        HistoryStore.Issue refreshedFollowUp = store.read("502");
        check(HistoryRefresh.linked(savedFollowUp, refreshedFollowUp));
        equal(typed, refreshedFollowUp.question);
        equal(submitted, HistoryRefresh.payload(refreshedFollowUp));
        System.out.println("HistoryRefreshTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
