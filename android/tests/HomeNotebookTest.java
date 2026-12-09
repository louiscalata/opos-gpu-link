package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class HomeNotebookTest {
    private static final String TITLE = "Home";

    public static void main(String[] args) {
        firstEnsureCreatesOneHome();
        secondEnsureIsANoOp();
        reuseByTitleWhenReservedIdAbsent();
        reuseByReservedIdWhenItExists();
        noSecondHomeAndLegacyUntouched();
        fullStoreSendsWithoutNotebookContext();
        askTargeting();
        homeContextIsItsOwn();
        deletedNotebookContextStaysEmpty();
        missingFixedNotebooksDiscardOrphanedContext();
        System.out.println("HomeNotebookTest: OK");
    }

    private static void firstEnsureCreatesOneHome() {
        NotebookStore store = store();
        NotebookStore.Notebook outcome = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        equal(HomeNotebook.HOME_NOTEBOOK_ID, outcome.id);
        equal(TITLE, outcome.title);
        equal(100L, outcome.createdAtMs);
        equal(1, store.notebooks().size());
        check(!HomeNotebook.HOME_NOTEBOOK_ID.equals(NotebookMigration.DEFAULT_NOTEBOOK_ID));
    }

    private static void secondEnsureIsANoOp() {
        NotebookStore store = store();
        NotebookStore.Notebook first = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        NotebookStore.Notebook second = HomeNotebook.ensure(store, null, null, null, TITLE, 900L);
        equal(first.id, second.id);
        equal(first.title, second.title);
        equal(first.createdAtMs, second.createdAtMs);
        equal(1, store.notebooks().size());
    }

    private static void reuseByTitleWhenReservedIdAbsent() {
        NotebookStore store = store();
        store.upsert(new NotebookStore.Notebook("7", 50L, TITLE));
        NotebookStore.Notebook outcome = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        equal("7", outcome.id);
        equal(1, store.notebooks().size());
        check(!store.hasNotebookId(HomeNotebook.HOME_NOTEBOOK_ID));
    }

    private static void reuseByReservedIdWhenItExists() {
        NotebookStore store = store();
        store.upsert(new NotebookStore.Notebook(HomeNotebook.HOME_NOTEBOOK_ID, 50L, "Other"));
        store.upsert(new NotebookStore.Notebook("7", 60L, TITLE));
        NotebookStore.Notebook outcome = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        equal(HomeNotebook.HOME_NOTEBOOK_ID, outcome.id);
        equal("Other", outcome.title);
        equal(2, store.notebooks().size());
    }

    private static void noSecondHomeAndLegacyUntouched() {
        NotebookStore store = store();
        store.upsert(new NotebookStore.Notebook(NotebookMigration.DEFAULT_NOTEBOOK_ID, 10L,
                NotebookMigration.DEFAULT_NOTEBOOK_TITLE));
        store.upsert(new NotebookStore.Notebook("2", 20L, "Work"));
        HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        HomeNotebook.ensure(store, null, null, null, TITLE, 200L);
        equal(3, store.notebooks().size());
        int homes = 0;
        for (NotebookStore.Notebook book : store.notebooks()) {
            if (TITLE.equals(book.title)) homes++;
        }
        equal(1, homes);
        NotebookStore.Notebook legacy = null;
        for (NotebookStore.Notebook book : store.notebooks()) {
            if (book.id.equals(NotebookMigration.DEFAULT_NOTEBOOK_ID)) legacy = book;
        }
        check(legacy != null);
        equal(NotebookMigration.DEFAULT_NOTEBOOK_TITLE, legacy.title);
        equal(10L, legacy.createdAtMs);
    }

    private static void fullStoreSendsWithoutNotebookContext() {
        NotebookStore store = store();
        for (int i = 1; i <= NotebookStore.MAX_NOTEBOOKS; i++) {
            store.upsert(new NotebookStore.Notebook(Integer.toString(i), i, "Book " + i));
        }
        int before = store.notebooks().size();
        NotebookStore.Notebook outcome = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        check(outcome == null);
        equal(before, store.notebooks().size());
        check(!store.hasNotebookId(HomeNotebook.HOME_NOTEBOOK_ID));
        for (NotebookStore.Notebook book : store.notebooks()) {
            check(!TITLE.equals(book.title));
        }

        String target = HomeNotebook.targetForAsk(false, "3", outcome);
        check(target == null);
        String question = "Can I still ask?";
        Map<String, String> payload = AskPayload.fields(question, 1, "", null, null, target);
        equal(question, payload.get("question"));
        check(payload.get("request_id").matches("[0-9a-f]{32}"));
        check(!payload.containsKey("notebook_context"));
    }

    private static void askTargeting() {
        NotebookStore store = store();
        store.upsert(new NotebookStore.Notebook("7", 50L, TITLE));
        NotebookStore.Notebook home = HomeNotebook.ensure(store, null, null, null, TITLE, 100L);
        equal("7", HomeNotebook.targetForAsk(false, "3", home));
        equal("7", HomeNotebook.targetForAsk(false, null, home));
        equal("7", HomeNotebook.targetForAsk(false, "", home));
        equal("3", HomeNotebook.targetForAsk(true, "3", home));
        check(HomeNotebook.targetForAsk(true, null, home) == null);
        check(HomeNotebook.targetForAsk(true, "", home) == null);
        check(HomeNotebook.targetForAsk(false, "3", null) == null);
    }

    private static void homeContextIsItsOwn() {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookStore notebooks = new NotebookStore(store);
        NotebookMemory memory = new NotebookMemory(store);
        NotebookCorrections corrections = new NotebookCorrections(store);

        String homeId = HomeNotebook.ensure(notebooks, null, memory, corrections, TITLE, 100L).id;
        String otherId = "2";
        notebooks.upsert(new NotebookStore.Notebook(otherId, 50L, "Work"));

        memory.write(homeId, "- The office is in Paris\n- The office is open");
        corrections.record(homeId, "Paris", "Lyon", 1);
        corrections.record(homeId, "Paris", "Lyon", 2);
        memory.write(otherId, "- The office is in Berlin");

        String question = "Where is the office?";
        NotebookStore.Notebook home = HomeNotebook.ensure(notebooks, null, memory, corrections, TITLE, 100L);
        String target = HomeNotebook.targetForAsk(false, otherId, home);
        String withHome = NotebookContext.forNotebook(memory, corrections, target, question);
        check(withHome.contains(NotebookMemory.HEADING.trim()));
        check(withHome.contains("The office is in Lyon"));
        check(withHome.contains("The office is open"));
        check(withHome.endsWith("Question:\n" + question));
        check(!withHome.contains("Berlin"));

        String withOther = NotebookContext.forNotebook(memory, corrections, otherId, question);
        check(withOther.contains("Berlin"));
        check(!withOther.contains("Paris"));
        check(!withOther.contains("Lyon"));

        String epoch = "a".repeat(32);
        Map<String, String> payload = AskPayload.fields(
                question, 2, epoch, memory, corrections, target);
        equal(question, payload.get("question"));
        equal(withHome, payload.get("notebook_context"));
        equal(epoch, payload.get("request_id_epoch"));
        check(payload.get("request_id").matches("[0-9a-f]{32}"));
        check(AskPayload.matchesQuestion(payload.get("question"), question));
        check(!AskPayload.matchesQuestion(payload.get("question"), withHome));

        Map<String, String> anotherAsk = AskPayload.fields(
                question, 1, epoch, memory, corrections, otherId);
        equal(withOther, anotherAsk.get("notebook_context"));
        check(!anotherAsk.get("request_id").equals(payload.get("request_id")));
        check(!anotherAsk.containsKey("request_id_epoch"));
        equal(Map.of("question", question), AskPayload.fields(
                question, 0, epoch, memory, corrections, target));
        for (String emptyTarget : new String[]{null, "8"}) {
            Map<String, String> plain = AskPayload.fields(
                    question, 2, epoch, memory, corrections, emptyTarget);
            equal(question, plain.get("question"));
            check(plain.containsKey("request_id"));
            check(!plain.containsKey("notebook_context"));
        }
    }

    private static void deletedNotebookContextStaysEmpty() {
        HistoryStore.Store preferences = preferences();
        NotebookStore notebooks = new NotebookStore(preferences);
        NotebookMemory memory = new NotebookMemory(preferences);
        NotebookCorrections corrections = new NotebookCorrections(preferences);
        String defaultId = NotebookMigration.DEFAULT_NOTEBOOK_ID;
        NotebookStore.Notebook defaultBook = new NotebookStore.Notebook(
                defaultId, 10L, NotebookMigration.DEFAULT_NOTEBOOK_TITLE);
        notebooks.upsert(defaultBook);
        String homeId = HomeNotebook.ensure(notebooks, null, memory, corrections, TITLE, 20L).id;
        String question = "Where is the office?";
        NotebookChats chats = new NotebookChats(preferences);
        chats.add(defaultId, "10", 1);
        chats.add(homeId, "20", 1);

        for (String id : List.of(defaultId, homeId)) {
            memory.write(id, "The office is in Paris");
            corrections.record(id, "Paris", "Lyon", 1);
            corrections.record(id, "Paris", "Lyon", 2);
            check(NotebookContext.forNotebook(memory, corrections, id, question).contains("Lyon"));
        }

        NotebookCleanup.clearOwnedRecords(null, memory, corrections, defaultId);
        notebooks.deleteNotebook(defaultId);
        notebooks.upsert(new NotebookStore.Notebook(defaultId, 30L, defaultBook.title));
        check(NotebookContext.forNotebook(memory, corrections, homeId, question).contains("Lyon"));

        NotebookCleanup.clearOwnedRecords(null, memory, corrections, homeId);
        notebooks.deleteNotebook(homeId);
        equal(homeId, HomeNotebook.ensure(notebooks, null, memory, corrections, TITLE, 40L).id);

        for (String id : List.of(defaultId, homeId)) {
            equal("", memory.read(id));
            equal(List.of(), corrections.list(id));
            equal(question, NotebookContext.forNotebook(memory, corrections, id, question));
            check(!AskPayload.fields(question, 1, "", memory, corrections, id)
                    .containsKey("notebook_context"));
        }
    }

    private static void missingFixedNotebooksDiscardOrphanedContext() {
        HistoryStore.Store preferences = preferences();
        NotebookStore notebooks = new NotebookStore(preferences);
        NotebookMemory memory = new NotebookMemory(preferences);
        NotebookCorrections corrections = new NotebookCorrections(preferences);
        String defaultId = NotebookMigration.DEFAULT_NOTEBOOK_ID;
        String homeId = HomeNotebook.HOME_NOTEBOOK_ID;
        String question = "Where is the office?";
        NotebookChats chats = new NotebookChats(preferences);
        chats.add(defaultId, "10", 1);
        chats.add(homeId, "20", 1);

        for (String id : List.of(defaultId, homeId)) {
            memory.write(id, "The office is in Paris");
            corrections.record(id, "Paris", "Nantes", 1);
            corrections.record(id, "Paris", "Nantes", 2);
            check(NotebookContext.forNotebook(memory, corrections, id, question).contains("Nantes"));
        }
        equal(List.of(), notebooks.notebooks());

        NotebookMigration.createDefault(notebooks, chats, memory, corrections, 10L);
        equal("", chats.notebookOf("10"));
        check(notebooks.hasNotebookId(defaultId));
        equal(homeId, HomeNotebook.ensure(notebooks, chats, memory, corrections, TITLE, 20L).id);
        equal("", chats.notebookOf("20"));

        for (String id : List.of(defaultId, homeId)) {
            equal("", memory.read(id));
            equal(List.of(), corrections.list(id));
            equal(question, NotebookContext.forNotebook(memory, corrections, id, question));
        }
    }

    private static NotebookStore store() {
        return new NotebookStore(preferences());
    }

    private static HistoryStore.Store preferences() {
        Map<String, String> values = new HashMap<>();
        return new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
