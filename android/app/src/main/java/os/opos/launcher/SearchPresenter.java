package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Pure formatting for History and notebook search rows, highlights, and older turn details. */
final class SearchPresenter {
    static final int MAX_SNIPPET_CODE_POINTS = 140;

    /** Half-open UTF-16 character offsets in the displayed text. */
    record HighlightRange(int start, int end) {}

    record HighlightedText(String text, List<HighlightRange> highlights) {}

    record HistoryRow(TurnStore.Turn turn, HistoryStore.Issue issue,
                      HighlightedText question, HighlightedText snippet, String answeredBy) {}

    record NoteRow(NotebookStore.Notebook notebook, NotebookStore.Note note,
                   HighlightedText notebookTitle, HighlightedText noteTitle,
                   HighlightedText snippet) {}

    record NotebookSearchResult(List<NotebookStore.Notebook> notebooks, List<NoteRow> notes) {}

    record TurnLaneDetail(String pane, String label, String state, String text) {}

    private SearchPresenter() {}

    static HighlightedText highlight(SearchQuery query, String text) {
        String safe = text == null ? "" : text;
        if (query == null || query.isEmpty() || safe.isEmpty()) {
            return new HighlightedText(safe, Collections.emptyList());
        }
        List<SearchQuery.Span> spans = query.highlights(safe);
        if (spans.isEmpty()) return new HighlightedText(safe, Collections.emptyList());
        List<HighlightRange> ranges = new ArrayList<>(spans.size());
        for (SearchQuery.Span span : spans) {
            int start = span.utf16Start(safe);
            int end = span.utf16End(safe);
            if (start >= 0 && end > start && end <= safe.length()) {
                ranges.add(new HighlightRange(start, end));
            }
        }
        return new HighlightedText(safe, Collections.unmodifiableList(ranges));
    }

    static HighlightedText snippet(SearchQuery query, String rawText, int maxCodePoints) {
        String normalized = collapseWhitespace(rawText);
        if (normalized.isEmpty() || maxCodePoints <= 0) {
            return new HighlightedText("", Collections.emptyList());
        }
        int totalPoints = normalized.codePointCount(0, normalized.length());
        if (totalPoints <= maxCodePoints) return highlight(query, normalized);
        List<SearchQuery.Span> spans = query == null ? Collections.emptyList() : query.highlights(normalized);
        int startPoint = 0;
        int firstMatchStart = spans.isEmpty() ? -1 : spans.get(0).start();
        if (firstMatchStart >= maxCodePoints / 3) {
            int lead = Math.min(32, maxCodePoints / 4);
            startPoint = Math.max(0, Math.min(firstMatchStart - lead, totalPoints - maxCodePoints));
            startPoint = advanceToWordStart(normalized, startPoint, firstMatchStart);
        }
        int endPoint = Math.min(totalPoints, startPoint + maxCodePoints);
        if (endPoint < totalPoints) {
            int minEnd = firstMatchStart >= 0 ? Math.min(totalPoints, spans.get(0).end()) : startPoint + 1;
            endPoint = retreatToWordEnd(normalized, startPoint, endPoint, minEnd);
        }
        int uStart = safeBoundaryStart(normalized, normalized.offsetByCodePoints(0, startPoint));
        int uEnd = safeBoundaryEnd(normalized, uStart, normalized.offsetByCodePoints(0, endPoint));
        StringBuilder excerpt = new StringBuilder();
        if (uStart > 0) excerpt.append('…');
        excerpt.append(normalized, uStart, uEnd);
        if (uEnd < normalized.length()) excerpt.append('…');
        return highlight(query, excerpt.toString());
    }

    static List<HistoryRow> historyRows(List<TurnSearch.Match> matches,
                                        Function<String, HistoryStore.Issue> issueLookup,
                                        SearchQuery query) {
        List<HistoryRow> rows = new ArrayList<>();
        for (TurnSearch.Match match : matches) {
            if (match.turn == null) continue;
            HistoryStore.Issue issue = issueLookup == null ? null : issueLookup.apply(match.turn.id);
            rows.add(historyRow(match, issue, query));
        }
        return rows;
    }

    static HistoryRow historyRow(TurnSearch.Match match, HistoryStore.Issue issue, SearchQuery query) {
        TurnStore.Turn turn = match.turn;
        String questionText = issue != null && !issue.question.isEmpty() ? issue.question : turn.question;
        HighlightedText question = highlight(query, questionText);
        List<TurnLaneDetail> lanes = turnLanes(turn);
        String chosenAnswer = "";
        for (TurnLaneDetail lane : lanes) {
            if (lane.text().isEmpty()) continue;
            if (chosenAnswer.isEmpty()) chosenAnswer = lane.text();
            if (query != null && !query.highlights(lane.text()).isEmpty()) {
                chosenAnswer = lane.text();
                break;
            }
        }
        HighlightedText answerSnippet = snippet(query, chosenAnswer, MAX_SNIPPET_CODE_POINTS);
        String answeredBy;
        if (issue != null) {
            answeredBy = BackIssue.from(issue).answeredBy;
        } else {
            List<String> names = new ArrayList<>();
            for (TurnLaneDetail lane : lanes) {
                if (!lane.text().trim().isEmpty()
                        || lane.state().equalsIgnoreCase("done")
                        || lane.state().startsWith("Done")) {
                    names.add(lane.label());
                }
            }
            answeredBy = String.join(", ", names);
        }
        return new HistoryRow(turn, issue, question, answerSnippet, answeredBy);
    }

    static NoteRow noteRow(TurnSearch.Match match, SearchQuery query, String emptyNoteLabel) {
        NotebookStore.Notebook notebook = match.note.notebook();
        NotebookStore.Note note = match.note.note();
        HighlightedText notebookTitle = highlight(query, notebook.title);
        HighlightedText noteTitle = highlight(query, noteDisplayTitle(note, emptyNoteLabel));
        String body = collapseWhitespace(note.text);
        String tags = note.tags.isEmpty() ? "" : String.join(" · ", note.tags);
        String chosen;
        if (!body.isEmpty() && query != null && !query.highlights(body).isEmpty()) {
            chosen = body;
        } else if (!tags.isEmpty() && query != null && !query.highlights(tags).isEmpty()) {
            chosen = tags;
        } else {
            chosen = !body.isEmpty() ? body : tags;
        }
        return new NoteRow(notebook, note, notebookTitle, noteTitle,
                snippet(query, chosen, MAX_SNIPPET_CODE_POINTS));
    }

    static List<TurnSearch.NoteDocument> visibleNoteDocuments(NotebookStore store,
                                                              String pendingDeleteId) {
        if (store == null) return Collections.emptyList();
        Map<String, NotebookStore.Notebook> booksById = new HashMap<>();
        for (NotebookStore.Notebook book : store.notebooks()) {
            booksById.put(book.id, book);
        }
        if (booksById.isEmpty()) return Collections.emptyList();
        List<TurnSearch.NoteDocument> documents = new ArrayList<>();
        for (NotebookStore.Note note : store.visibleNotes(pendingDeleteId)) {
            NotebookStore.Notebook book = booksById.get(note.notebookId);
            if (book != null) documents.add(new TurnSearch.NoteDocument(book, note));
        }
        return documents;
    }

    static List<NotebookStore.Notebook> matchingNotebooks(SearchQuery query,
                                                          List<NotebookStore.Notebook> notebooks) {
        if (query == null || query.isEmpty()) return notebooks;
        String foldedRaw = WordPieceTokenizer.fold(query.text().trim());
        boolean hasPhrases = !query.phrases().isEmpty();
        List<NotebookStore.Notebook> result = new ArrayList<>();
        for (NotebookStore.Notebook book : notebooks) {
            if (hasPhrases) {
                if (query.matchesPhrases(Collections.singletonList(book.title))
                        && !query.highlights(book.title).isEmpty()) {
                    result.add(book);
                }
            } else if (!query.highlights(book.title).isEmpty()
                    || (!foldedRaw.isEmpty() && WordPieceTokenizer.fold(book.title).contains(foldedRaw))) {
                result.add(book);
            }
        }
        return result;
    }

    static List<TurnLaneDetail> turnLanes(TurnStore.Turn turn) {
        Map<String, TurnStore.Lane> ordered = new LinkedHashMap<>();
        for (String pane : PaneKeys.knownPanes()) {
            TurnStore.Lane lane = turn.lanes.get(pane);
            if (lane != null) ordered.put(pane, lane);
        }
        for (Map.Entry<String, TurnStore.Lane> entry : turn.lanes.entrySet()) {
            ordered.putIfAbsent(entry.getKey(), entry.getValue());
        }
        List<TurnLaneDetail> details = new ArrayList<>(ordered.size());
        for (Map.Entry<String, TurnStore.Lane> entry : ordered.entrySet()) {
            String pane = entry.getKey();
            TurnStore.Lane lane = entry.getValue();
            details.add(new TurnLaneDetail(pane, PaneKeys.fallbackLabel(pane),
                    lane.state, AnswerDisplay.text(pane, lane.text)));
        }
        return details;
    }

    static String noteDisplayTitle(NotebookStore.Note note, String emptyNoteLabel) {
        if (!note.title.isEmpty()) return note.title;
        String text = note.text.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "")
                .replaceAll("[*_~`]", "").trim();
        String title = text.split("\\R", 2)[0].trim();
        return title.isEmpty() ? emptyNoteLabel : title;
    }

    private static String collapseWhitespace(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); ) {
            int point = raw.codePointAt(i);
            int chars = Character.charCount(point);
            if (Character.isWhitespace(point) || Character.isSpaceChar(point)) {
                if (out.length() > 0) pendingSpace = true;
            } else {
                if (pendingSpace) {
                    out.append(' ');
                    pendingSpace = false;
                }
                out.append(raw, i, i + chars);
            }
            i += chars;
        }
        return out.toString();
    }

    private static int advanceToWordStart(String text, int startPoint, int limitPoint) {
        if (startPoint <= 0 || startPoint >= limitPoint) return startPoint;
        int offset = text.offsetByCodePoints(0, startPoint);
        if (offset > 0 && text.codePointBefore(offset) == ' ') return startPoint;
        int maxSteps = Math.min(limitPoint - startPoint, 16);
        for (int step = 0; step < maxSteps && offset < text.length(); step++) {
            int point = text.codePointAt(offset);
            offset += Character.charCount(point);
            if (point == ' ' && startPoint + step + 1 <= limitPoint) {
                return startPoint + step + 1;
            }
        }
        return startPoint;
    }

    private static int retreatToWordEnd(String text, int startPoint, int endPoint, int minEnd) {
        int floor = Math.max(startPoint + 1, minEnd);
        if (endPoint <= floor) return endPoint;
        int offset = text.offsetByCodePoints(0, endPoint);
        if (offset < text.length() && text.codePointAt(offset) == ' ') return endPoint;
        int cursor = offset;
        int maxSteps = Math.min(endPoint - floor, 16);
        for (int step = 1; step <= maxSteps && cursor > 0; step++) {
            int point = text.codePointBefore(cursor);
            cursor -= Character.charCount(point);
            if (point == ' ') return endPoint - step;
        }
        return endPoint;
    }

    private static boolean extendsCluster(int point) {
        int type = Character.getType(point);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK
                || point == 0x200d
                || (point >= 0x1f3fb && point <= 0x1f3ff);
    }

    private static int safeBoundaryStart(String text, int offset) {
        int pos = offset;
        while (pos > 0 && pos < text.length()) {
            int point = text.codePointAt(pos);
            int prev = text.codePointBefore(pos);
            if (extendsCluster(point) || prev == 0x200d) {
                pos -= Character.charCount(prev);
            } else {
                break;
            }
        }
        return pos;
    }

    private static int safeBoundaryEnd(String text, int start, int offset) {
        int pos = offset;
        while (pos > start && pos < text.length()) {
            int next = text.codePointAt(pos);
            int prev = text.codePointBefore(pos);
            if (extendsCluster(next) || prev == 0x200d) {
                pos -= Character.charCount(prev);
            } else {
                break;
            }
        }
        if (pos <= start) {
            pos = offset;
            while (pos < text.length()) {
                int next = text.codePointAt(pos);
                int prev = pos > start ? text.codePointBefore(pos) : 0;
                if (extendsCluster(next) || prev == 0x200d) {
                    pos += Character.charCount(next);
                } else {
                    break;
                }
            }
        }
        return pos;
    }
}
