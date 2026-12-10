package os.opos.launcher;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SearchCoreTest {
    public static void main(String[] args) {
        parsingAndPhrases();
        highlights();
        notesAndScopes();
        debounceAndEmptyQuery();
        System.out.println("SearchCoreTest: OK");
    }

    private static void parsingAndPhrases() {
        SearchQuery query = SearchQuery.parse("CAFÉ \"Thé Noir\" “東京”");
        equal(Set.of("cafe", "the", "noir", "東", "京"), query.terms());
        equal(List.of(List.of("the", "noir"), List.of("東", "京")), query.phrases());
        equal(Set.of("unfinished", "quote"), SearchQuery.parse("\"unfinished quote").terms());
        equal(List.of(), SearchQuery.parse("\"unfinished quote").phrases());

        TurnSearch search = new TurnSearch();
        search.rebuild(List.of(turn("1", "Thé noir in 東京", "CafÉ"),
                turn("2", "thé", "noir in 東京"), turn("3", "noir thé in 東京", ""),
                turn("4", "Thé noir in 東西京", ""), turn("5", "thé-noir in 東京", "")));
        equal(Set.of("1", "5"), Set.copyOf(turnIds(search.search(query, TurnSearch.Scope.HISTORY, 10))));
        equal(List.of("1"), turnIds(search.search(SearchQuery.parse("cafe"), TurnSearch.Scope.HISTORY, 10)));
        equal(List.of(), turnIds(search.search(SearchQuery.parse("caf"), TurnSearch.Scope.HISTORY, 10)));
    }

    private static void highlights() {
        SearchQuery query = SearchQuery.parse("\"café noir\" \"東京\" 👩🏽‍💻");
        String answer = "😀 Cafe\u0301 noir 東京 👩🏽‍💻!";
        List<SearchQuery.Span> spans = query.highlights(answer);
        equal(List.of(new SearchQuery.Span(2, 12), new SearchQuery.Span(13, 15),
                new SearchQuery.Span(16, 20)), spans);
        equal(List.of("Cafe\u0301 noir", "東京", "👩🏽‍💻"), spans.stream()
                .map(span -> answer.substring(span.utf16Start(answer), span.utf16End(answer))).toList());

        String question = "𠮷野で CAFÉ?";
        equal(List.of(new SearchQuery.Span(0, 2), new SearchQuery.Span(4, 8)),
                SearchQuery.parse("\"𠮷野\" cafe").highlights(question));
        equal(List.of(new SearchQuery.Span(0, 3), new SearchQuery.Span(9, 10)),
                SearchQuery.parse("\"a b\" b").highlights("a b a xx b"));
        equal(List.of(new SearchQuery.Span(2, 5)),
                SearchQuery.parse("한").highlights("🇰🇷\u1112\u1161\u11ab글"));
        equal(List.of(), SearchQuery.parse("\"new york\"").highlights("new jobs in york"));
    }

    private static void notesAndScopes() {
        TurnSearch search = new TurnSearch();
        NotebookStore.Notebook science = new NotebookStore.Notebook("10", 10, "Scïence board");
        NotebookStore.Notebook garden = new NotebookStore.Notebook("11", 11, "Garden");
        search.rebuild(List.of(turn("1", "science", "pulsars"), turn("2", "science", "chemistry")));
        double historyScore = search.search("science", turn -> true, 1).get(0).score;
        search.upsertNote(science, note("1", science, "Milky Way", "nebula science", "starlight"));
        search.upsertNote(science, note("3", science, "Loose leaf", "science", "astronomy"));
        equal(Set.of("1", "3"), Set.copyOf(search.search(SearchQuery.parse("\"science board\""),
                TurnSearch.Scope.NOTEBOOKS, 10).stream().map(match -> match.note.note().id).toList()));
        for (String input : List.of("\"milky way\"", "nebula", "starlight")) {
            equal("1", search.search(SearchQuery.parse(input), TurnSearch.Scope.NOTEBOOKS, 10).get(0).note.note().id);
        }
        equal(historyScore, search.search("science", turn -> true, 1).get(0).score);
        equal(2, search.search(SearchQuery.parse("science"), TurnSearch.Scope.HISTORY, 10).size());
        equal(2, search.search(SearchQuery.parse("science"), TurnSearch.Scope.NOTEBOOKS, 10).size());
        equal(4, search.search(SearchQuery.parse("science"), TurnSearch.Scope.ALL, 10).size());
        equal(List.of(), search.search(SearchQuery.parse("\"board milky\""), TurnSearch.Scope.ALL, 10));

        search.upsertNote(science, note("1", science, "New title", "updated", "newtag"));
        equal(List.of(), search.search(SearchQuery.parse("nebula starlight"), TurnSearch.Scope.ALL, 10));
        equal("1", search.search(SearchQuery.parse("newtag"), TurnSearch.Scope.NOTEBOOKS, 1).get(0).note.note().id);
        search.upsertNote(garden, note("1", garden, "New title", "updated", "newtag"));
        equal(1, search.search(SearchQuery.parse("science"), TurnSearch.Scope.NOTEBOOKS, 10).size());
        search.removeNotebook(science.id);
        equal(List.of(), search.search(SearchQuery.parse("astronomy"), TurnSearch.Scope.NOTEBOOKS, 10));
        search.rebuild(List.of(turn("1", "science", "pulsars")));
        equal("11", search.search(SearchQuery.parse("garden"), TurnSearch.Scope.ALL, 1).get(0).note.notebook().id);
        search.removeNote("1");
        search.removeNote("1");
        equal(List.of(), search.search(SearchQuery.parse("garden newtag"), TurnSearch.Scope.ALL, 10));
        equal(List.of("1"), turnIds(search.search(SearchQuery.parse("pulsars"), TurnSearch.Scope.ALL, 10)));
    }

    private static void debounceAndEmptyQuery() {
        SearchDebounce debounce = new SearchDebounce();
        SearchDebounce.Request first = debounce.submit("alpha");
        SearchDebounce.Request second = debounce.submit("beta");
        SearchDebounce.Request empty = debounce.submit("  \t");
        equal(150L, second.delayMs());
        equal(0L, empty.delayMs());
        equal(true, first.id() < second.id() && second.id() < empty.id());
        equal(false, debounce.isCurrent(first.id()));
        equal(false, debounce.isCurrent(second.id()));
        equal(true, debounce.isCurrent(empty.id()));
        List<String> current = List.of("newest", "middle", "oldest");
        equal(true, empty.query().resultsOr(current, () -> {
            throw new AssertionError("Empty query must use the existing list");
        }) == current);
        equal(List.of("ranked"), second.query().resultsOr(current, () -> List.of("ranked")));
        debounce.invalidate();
        equal(false, debounce.isCurrent(empty.id()));
        equal(true, SearchQuery.parse("\" \" ,,,").isEmpty());
    }

    private static NotebookStore.Note note(String id, NotebookStore.Notebook notebook,
                                           String title, String text, String tag) {
        return new NotebookStore.Note(id, notebook.id, Long.parseLong(id), title, text, List.of(tag), List.of());
    }

    private static TurnStore.Turn turn(String id, String question, String answer) {
        return new TurnStore.Turn(id, "", Long.parseLong(id), question, "", "",
                Map.of("model", new TurnStore.Lane("done", answer)));
    }

    private static List<String> turnIds(List<TurnSearch.Match> matches) {
        return matches.stream().map(match -> match.turn.id).toList();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
