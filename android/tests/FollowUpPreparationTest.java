package os.opos.launcher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;

public final class FollowUpPreparationTest {
    public static void main(String[] args) {
        stopAndResume();
        recreateWithDelayedCompletion();
        replaceAndCancel();
        System.out.println("FollowUpPreparationTest: OK");
    }

    private static void stopAndResume() {
        Queue<Runnable> worker = new ArrayDeque<>();
        Queue<Runnable> main = new ArrayDeque<>();
        FollowUpPreparation preparation = new FollowUpPreparation(worker::add, main::add);
        List<String> sent = new ArrayList<>();
        FollowUpPreparation.Listener editor = (request, packed, failure) -> {
            equal(null, failure);
            sent.add(packed.wire());
        };
        FollowUpPreparation.Request request = request(1, "Why?");
        preparation.attach(editor);
        preparation.start(request, () -> new FollowUpPreparation.Packed("packed draft", false, LoopGuard.Stage.PACKED));
        preparation.start(request, () -> { throw new AssertionError("Duplicate packing"); });
        equal(1, worker.size());
        preparation.detach(editor);
        worker.remove().run();
        main.remove().run();
        equal(request, preparation.pending());
        equal(List.of(), sent);
        preparation.attach(editor);
        preparation.attach(editor);
        equal(List.of("packed draft"), sent);
        equal(null, preparation.pending());
    }

    private static void recreateWithDelayedCompletion() {
        for (boolean finishesBeforeRestore : new boolean[]{false, true}) {
            Queue<Runnable> worker = new ArrayDeque<>();
            Queue<Runnable> main = new ArrayDeque<>();
            FollowUpPreparation preparation = new FollowUpPreparation(worker::add, main::add);
            FollowUpPreparation.Request original = request(4, "Which one?");
            List<String> sent = new ArrayList<>();
            FollowUpPreparation.Listener departing = (request, packed, failure) -> {
                throw new AssertionError("Departing editor received the Send");
            };
            FollowUpPreparation.Listener current = (request, packed, failure) -> {
                equal(null, failure);
                equal(original.draft(), request(4, "Which one?").draft());
                equal(original.draft(), request.draft());
                equal(original.anchor(), request.anchor());
                sent.add(packed.wire());
            };
            preparation.attach(departing);
            preparation.start(original, () -> new FollowUpPreparation.Packed("packed before fold", true, LoopGuard.Stage.PACKED));
            preparation.detach(departing);
            worker.remove().run();
            if (finishesBeforeRestore) main.remove().run();
            equal(List.of(), sent);
            equal(original.anchor(), preparation.pending().anchor());
            preparation.attach(current);
            preparation.detach(departing);
            if (!finishesBeforeRestore) main.remove().run();
            preparation.attach(current);
            equal(List.of("packed before fold"), sent);
            equal(null, preparation.pending());
        }
    }

    private static void replaceAndCancel() {
        Queue<Runnable> worker = new ArrayDeque<>();
        Queue<Runnable> main = new ArrayDeque<>();
        FollowUpPreparation preparation = new FollowUpPreparation(worker::add, main::add);
        List<String> sent = new ArrayList<>();
        preparation.attach((request, packed, failure) -> {
            equal(null, failure);
            sent.add(request.draft().typed());
        });
        List<String> started = new ArrayList<>();
        preparation.start(request(1, "Old draft"), () -> {
            started.add("old");
            return new FollowUpPreparation.Packed("old", false, LoopGuard.Stage.PACKED);
        });
        preparation.start(request(2, "New draft"), () -> new FollowUpPreparation.Packed("new", false, LoopGuard.Stage.PACKED));
        worker.remove().run();
        main.remove().run();
        equal(List.of(), sent);
        worker.remove().run();
        main.remove().run();
        equal(List.of("New draft"), sent);
        preparation.start(request(3, "Cancelled draft"), () -> {
            started.add("cancelled");
            return new FollowUpPreparation.Packed("cancelled", false, LoopGuard.Stage.PACKED);
        });
        preparation.cancel();
        worker.remove().run();
        main.remove().run();
        equal(List.of("New draft"), sent);
        equal(List.of(), started);
    }

    private static FollowUpPreparation.Request request(long revision, String question) {
        HistoryStore.Issue anchor = new HistoryStore.Issue("7", 7, "Anchor", "", "", List.of());
        return new FollowUpPreparation.Request(new FollowUpPreparation.Draft(revision, question,
                anchor.id, FollowUpContext.Source.CHAIN, "phone", ""), anchor, false, "request-" + revision, List.of("phone"));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
