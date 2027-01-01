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
        equal("Why do GPUs help with AI?", HistoryRefresh.payload(
                HistoryRefresh.replayableIssue(refresh, id -> HistoryRefresh.open(issues, id))));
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
        equal("Why do GPUs help with AI?", HistoryRefresh.payload(
                HistoryRefresh.replayableIssue(savedRefresh, store::read)));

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
        FollowUpSubmission followUp = new FollowUpSubmission(submitted, typed, anchor.id);
        HistoryRefresh.Archive archive = new HistoryRefresh.Archive();
        archive.accepted(1, false);
        // The phone can report a normalized prompt. History must replay what was sent.
        String accepted = submitted + "\n";
        check(store.archive(archive.issue(501, accepted, followUp.withAcceptedWire(accepted),
                "", "", List.of(phoneThen), false, "1"), true, false));

        HistoryStore.Issue savedFollowUp = store.read("501");
        equal(typed, savedFollowUp.question);
        equal(anchor.id, savedFollowUp.parentId);
        equal(submitted, savedFollowUp.submittedPrompt);
        check(HistoryRefresh.canRefresh(savedFollowUp));
        String payload = HistoryRefresh.payload(savedFollowUp);
        equal(submitted, payload);
        FollowUpSubmission replay = HistoryRefresh.followUp(savedFollowUp);
        equal(typed, replay.display(payload));
        equal(anchor.id, replay.parentId());
        equal(submitted, AskRequestBody.build(payload, replay, List.of("phone"), 0, "",
                null).get("question"));

        archive.sent(savedFollowUp, 2);
        archive.accepted(2, false);
        check(store.archive(archive.issue(502, payload, replay, "", "", List.of(phoneNow),
                false, "1"), true, false));
        HistoryStore.Issue refreshedFollowUp = store.read("502");
        check(HistoryRefresh.linked(savedFollowUp, refreshedFollowUp));
        equal(typed, refreshedFollowUp.question);
        equal(submitted, HistoryRefresh.payload(refreshedFollowUp));

        String standalone = "How do solar panels work?";
        store.upsert(new HistoryStore.Issue(refreshedFollowUp.id, refreshedFollowUp.askedAtMs,
                standalone, "", "", List.of(phoneNow)));
        HistoryStore.Issue replacement = store.read(refreshedFollowUp.id);
        equal(standalone, HistoryRefresh.payload(
                HistoryRefresh.replayableIssue(replacement, store::read)));
        equal("", replacement.sourceId);
        equal("", replacement.submittedPrompt);

        failedDispatch(store, savedFollowUp, replay, phoneNow);

        // Version 4 Refresh retained source 406 but dropped the parent and packed prompt.
        values.put("history_issue_v1_407", "AAAABAAAAAM0MDcAAAAAAAABlwAAACNXaGF0IGNvdW50cnkgaXM"
                + "gdGhlIHNlY29uZCBzdG9wIGluPwAAAAAAAAAAAQAAAAAAAAAAAzQwNgAAAAExAAAAAA==");
        HistoryStore.Issue oldRefresh = store.read("407");
        equal("406", oldRefresh.sourceId);
        equal("", oldRefresh.parentId);
        equal("", HistoryRefresh.payload(oldRefresh));
        check(!HistoryRefresh.canRefresh(oldRefresh));
        check(!HistoryRefresh.canRefresh(HistoryRefresh.replayableIssue(oldRefresh, store::read)));
        values.remove("history_issue_v1_406");
        check(!HistoryRefresh.canRefresh(HistoryRefresh.replayableIssue(oldRefresh, store::read)));
        check(!HistoryRefresh.canRefresh(HistoryRefresh.replayableIssue(oldRefresh, id -> {
            throw new ClassCastException(id);
        })));

        archive.accepted(3, false);
        check(store.archive(archive.issue(406, submitted, followUp, "", "", List.of(phoneThen),
                false, "1"), true, false));
        HistoryStore.Issue recovered = HistoryRefresh.replayableIssue(oldRefresh, store::read);
        equal(submitted, HistoryRefresh.payload(recovered));
        check(HistoryRefresh.canRefresh(recovered));
        equal(anchor.id, HistoryRefresh.followUp(recovered).parentId());
        equal("406", HistoryRefresh.rootId(oldRefresh));
        refreshAfterEviction(store, original, phoneNow);
        retryPreservesRefreshLink(store, original, phoneNow);
        System.out.println("HistoryRefreshTest: OK");
    }

    private static void refreshAfterEviction(HistoryStore store, HistoryStore.Issue original,
                                             HistoryStore.Lane lane) {
        store.clear();
        store.upsert(original);
        HistoryRefresh.Archive archive = new HistoryRefresh.Archive();
        archive.sent(original, 1);
        archive.accepted(1, false);
        String prompt = HistoryRefresh.payload(original);
        check(store.archive(archive.issue(101, prompt, null, "", "",
                List.of(lane.withState("Streaming")), false, "1"), false, true));
        equal(prompt, store.read("101").submittedPrompt);
        archive.clearAccepted();
        check(store.archive(archive.issue(101, prompt, null, "", "", List.of(lane),
                false, "1"), true, false));
        equal(lane.state, store.read("101").lanes.get(0).state);

        archive.accepted(2, false);
        check(store.archive(archive.issue(102, prompt, null, "", "", List.of(lane),
                false, "1"), true, false));
        HistoryStore.Issue independent = store.read("102");
        equal("", independent.sourceId);
        equal("", independent.submittedPrompt);

        for (int id = 103; id <= 100 + HistoryStore.MAX_ISSUES; id++) {
            store.upsert(new HistoryStore.Issue(Integer.toString(id), id, "Another question",
                    "", "", List.of(lane)));
        }
        equal(HistoryStore.MAX_ISSUES, store.list().size());
        check(store.read(original.id) == null);
        HistoryStore.Issue refreshed = store.read("101");
        equal(original.id, refreshed.sourceId);
        HistoryStore.Issue replay = HistoryRefresh.replayableIssue(refreshed, store::read);
        equal(prompt, HistoryRefresh.payload(replay));
        check(HistoryRefresh.canRefresh(replay));
        check(HistoryRefresh.followUp(replay) == null);
    }

    private static void retryPreservesRefreshLink(HistoryStore store, HistoryStore.Issue original,
                                                  HistoryStore.Lane lane) {
        HistoryRefresh.Archive archive = new HistoryRefresh.Archive();
        archive.sent(original, 1);
        archive.accepted(1, false);
        archive.accepted(2, true);
        check(store.archive(archive.issue(200, original.question, null, "", "", List.of(lane),
                false, "1"), true, false));
        equal(original.id, store.read("200").sourceId);
        archive.accepted(3, true);
        check(store.archive(archive.issue(201, original.question, null, "", "", List.of(lane),
                false, "1"), true, false));
        equal(original.id, store.read("201").sourceId);
    }

    private static void failedDispatch(HistoryStore store, HistoryStore.Issue target,
                                       FollowUpSubmission replay, HistoryStore.Lane lane) {
        HistoryRefresh.Archive archive = new HistoryRefresh.Archive();
        archive.sent(target, 1);
        // Dispatch of send 1 fails. Send 2 independently asks the same follow-up.
        archive.accepted(2, false);
        check(store.archive(archive.issue(503, replay.wire(), replay, "", "", List.of(lane),
                false, "1"), true, false));
        HistoryStore.Issue independent = store.read("503");
        equal("", independent.sourceId);
        equal(replay.parentId(), independent.parentId);
        equal(replay.submittedWire(), independent.submittedPrompt);
        check(!HistoryRefresh.linked(target, independent));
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
