// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The answer store from phone-service {@code opos.ai_answers.AnswerStore}, for the Play build's in-app link
 * service. It keeps answers in memory and sends every change through a {@link Sink} first, so a failed
 * write leaves memory unchanged. {@link #load} is the start-up scan: it takes records already read from
 * storage, drops invalid ones, recovers interrupted answers in one change, and writes each recovered record
 * once, retrying any failed recovery write after later successful saves. Encrypted on-disk records come in a
 * later part.
 *
 * <p>Waiting is derived, never stored: a pane's oldest queued answer waits only when the pane has no
 * loading, answering, or paused answer. Revisions rise once per change, and an answer's {@code rev} is the
 * store revision when it last changed. Methods are synchronized; returned answers are copies.
 */
final class AnswerStore {
    static final List<String> PANES = Collections.unmodifiableList(
            Arrays.asList("phone", "gpu", "g1", "g2", "g3", "m1", "m2", "m3", "m4"));
    static final List<String> PC_PANES = Collections.unmodifiableList(Arrays.asList("gpu", "g1", "g2", "g3"));
    static final List<String> STATES = Collections.unmodifiableList(Arrays.asList(
            "queued", "waiting", "loading", "answering", "paused", "done", "failed", "cancelled"));
    static final List<String> FINAL = Collections.unmodifiableList(Arrays.asList("done", "failed", "cancelled"));
    static final int MAX_ANSWERS = 50;
    static final List<String> LANE_PANES = Collections.unmodifiableList(Arrays.asList("m1", "m2", "m3", "m4"));
    private static final Pattern ERROR = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern ID = Pattern.compile("[0-9a-f]{12}");

    /** Receives each changed record before memory changes; throwing leaves the store unchanged. */
    interface Sink {
        void write(Record record) throws IOException;

        /** Delete a dropped answer's save. A failure is retried at each later ask and never fails one. */
        default void remove(String answerId) throws IOException {}
    }

    /**
     * One saved answer as storage found it, under the id in its name: a decoded record, or a fault. A
     * damaged save is one storage could not decode and has moved aside; an unreadable one is kept in place.
     */
    static final class Saved {
        final String id;
        final Record record;
        final boolean unreadable;

        private Saved(String id, Record record, boolean unreadable) {
            this.id = id;
            this.record = record;
            this.unreadable = unreadable;
        }

        static Saved record(String id, Record record) {
            return new Saved(id, Objects.requireNonNull(record), false);
        }

        static Saved damaged(String id) {
            return new Saved(id, null, false);
        }

        static Saved unreadable(String id) {
            return new Saved(id, null, true);
        }
    }

    /**
     * Why start-up blocks new computer questions. The shown text lives in {@code strings.xml}; the Python
     * service words the same two cases for its own setup.
     */
    enum Notice {
        NONE(0),
        UNREADABLE(R.string.answer_store_unreadable),
        DAMAGED(R.string.answer_store_damaged);

        final int resource;

        Notice(int resource) {
            this.resource = resource;
        }
    }

    /** A computer question refused because start-up left a {@link Notice}. */
    static final class NoticeException extends IOException {
        final Notice notice;

        NoticeException(Notice notice) {
            super("answer store notice " + notice);
            this.notice = notice;
        }
    }

    /** A refused operation, named like the Python exception it mirrors. */
    static final class AnswerException extends RuntimeException {
        final String kind;
        final String detail;

        AnswerException(String kind, String detail) {
            super(kind + ": " + detail);
            this.kind = kind;
            this.detail = detail;
        }
    }

    static final class Answer {
        String id;
        String pane;
        String question;
        String state;
        String text = "";
        long bytes;
        String model;
        String where = "";
        Long tokens;
        /** A {@code Long} or a {@code Double}, as Python keeps int and float apart. */
        Number tps;
        String finish;
        String error;
        long asked;
        long rev;
        String requestId;
        Long endedMs;
        String computerId;

        Answer copy() {
            Answer out = new Answer();
            out.id = id;
            out.pane = pane;
            out.question = question;
            out.state = state;
            out.text = text;
            out.bytes = bytes;
            out.model = model;
            out.where = where;
            out.tokens = tokens;
            out.tps = tps;
            out.finish = finish;
            out.error = error;
            out.asked = asked;
            out.rev = rev;
            out.requestId = requestId;
            out.endedMs = endedMs;
            out.computerId = computerId;
            return out;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Answer)) return false;
            Answer o = (Answer) other;
            return bytes == o.bytes && asked == o.asked && rev == o.rev && Objects.equals(id, o.id)
                    && Objects.equals(pane, o.pane) && Objects.equals(question, o.question)
                    && Objects.equals(state, o.state) && Objects.equals(text, o.text)
                    && Objects.equals(model, o.model) && Objects.equals(where, o.where)
                    && Objects.equals(tokens, o.tokens) && sameNumber(tps, o.tps)
                    && Objects.equals(finish, o.finish) && Objects.equals(error, o.error)
                    && Objects.equals(computerId, o.computerId) && Objects.equals(requestId, o.requestId) && Objects.equals(endedMs, o.endedMs);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, rev, state, bytes);
        }

        /** Python compares 12 and 12.0 as equal, so a note that only changes the number type is no change. */
        private static boolean sameNumber(Number a, Number b) {
            if (a == null || b == null) return a == b;
            return a.doubleValue() == b.doubleValue();
        }
    }

    static final class Record {
        Answer answer;
        Long finalOffset;
        long seq;
        String extraModelId;

        Record copy() {
            Record out = new Record();
            out.answer = answer.copy();
            out.finalOffset = finalOffset;
            out.seq = seq;
            out.extraModelId = extraModelId;
            return out;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Record)) return false;
            Record o = (Record) other;
            return seq == o.seq && answer.equals(o.answer) && Objects.equals(finalOffset, o.finalOffset)
                    && Objects.equals(extraModelId, o.extraModelId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(answer, seq);
        }
    }

    /** A consistent revision and copied answers, newest first. */
    static final class Snapshot {
        final long rev;
        final List<Answer> answers;

        Snapshot(long rev, List<Answer> answers) {
            this.rev = rev;
            this.answers = answers;
        }
    }

    private final Sink sink;
    private final LongSupplier clockMillis;
    private final Supplier<String> ids;
    private final LinkedHashMap<String, Record> records = new LinkedHashMap<>();
    private final LinkedHashSet<String> recoveries = new LinkedHashSet<>();
    /**
     * Ids storage may still hold: unreadable saves, refused saves it could not move aside, and answers this
     * store dropped from its history. A new answer never reuses one, so it cannot overwrite a kept file or be
     * deleted by a later removal. A refused save that was moved aside frees its id, as in Python.
     */
    private final LinkedHashSet<String> held = new LinkedHashSet<>();
    /** Dropped answers whose saves still need deleting. */
    private final LinkedHashSet<String> removals = new LinkedHashSet<>();
    /** Ids whose saves the scan refused; storage moves them aside so the next scan is clean. */
    private final List<String> refused = new ArrayList<>();
    private long rev;
    private Notice startupNotice = Notice.NONE;

    /** An empty store. */
    AnswerStore(Sink sink, LongSupplier clockMillis, Supplier<String> ids) {
        this.sink = sink;
        this.clockMillis = clockMillis;
        this.ids = ids;
    }

    /**
     * The start-up scan over every saved answer storage found. Names that are not answer ids are skipped.
     * An unreadable save or an invalid or damaged record sets {@link #startupNotice}, which blocks new
     * computer questions for this store's life. Storage must move every id in {@link #refused} aside, as
     * Python's Store does while reading, or the next scan finds it again. Unlike Python, which reports
     * damage once per file name per process, every scan that finds damage reports it. Interrupted
     * computer answers become paused (one open answer per pane; the rest queue), and interrupted phone and
     * model-lane answers fail with {@code restart}.
     * Recovery is one revision. A recovery write that fails is retried after each later successful save.
     */
    static AnswerStore load(Sink sink, LongSupplier clockMillis, Supplier<String> ids, List<Saved> saved) {
        AnswerStore store = new AnswerStore(sink, clockMillis, ids);
        synchronized (store) {
            store.scan(saved);
        }
        return store;
    }

    synchronized long rev() {
        return rev;
    }

    /** A start-up read fault or damage notice, kept until a fresh scan. */
    synchronized Notice startupNotice() {
        return startupNotice;
    }

    /**
     * Storage could not move a refused save aside: it stays where the next scan will find it, so this
     * counts as a read fault, as in Python, where a failed move fails the read.
     */
    synchronized void keptInPlace(String answerId) {
        startupNotice = Notice.UNREADABLE;
        held.add(answerId);
    }

    /** Ids of damaged or invalid saves found by the scan, in scan order, for storage to move aside. */
    synchronized List<String> refused() {
        return new ArrayList<>(refused);
    }

    /** Ids whose recovery writes still wait for a successful save; for tests. */
    synchronized List<String> pendingRecoveries() {
        return new ArrayList<>(recoveries);
    }

    private void scan(List<Saved> saved) {
        List<Record> loaded = new ArrayList<>();
        for (Saved item : saved) {
            if (item.id == null || !ID.matcher(item.id).matches()) continue;
            if (item.unreadable) {
                startupNotice = Notice.UNREADABLE;
                held.add(item.id);
                continue;
            }
            if (item.record == null || !valid(item.record, item.id)) {
                if (startupNotice == Notice.NONE) startupNotice = Notice.DAMAGED;
                refused.add(item.id);
                continue;
            }
            Record record = item.record.copy();
            Answer answer = record.answer;
            if (answer.state.equals("waiting")) answer.state = "queued";
            if (answer.endedMs != null && (!isFinal(answer.state) || answer.endedMs < 0)) answer.endedMs = null;
            loaded.add(record);
        }
        loaded.sort(Comparator.comparingLong((Record r) -> r.seq).thenComparing(r -> r.answer.id));
        long highest = 0;
        for (Record record : loaded) {
            records.put(record.answer.id, record);
            highest = Math.max(highest, record.answer.rev);
        }
        rev = highest;
        LinkedHashMap<String, Record> recovered = new LinkedHashMap<>(records);
        for (Map.Entry<String, Record> entry : recovered.entrySet()) {
            Answer answer = entry.getValue().answer;
            boolean pc = PC_PANES.contains(answer.pane);
            boolean lane = LANE_PANES.contains(answer.pane);
            if (answer.state.equals("loading") || answer.state.equals("answering")
                    || (answer.pane.equals("phone") && answer.state.equals("queued"))
                    || (lane && (answer.state.equals("queued") || answer.state.equals("paused")))) {
                Record copy = entry.getValue().copy();
                copy.answer.state = pc ? "paused" : "failed";
                if (!pc) copy.answer.error = "restart";
                entry.setValue(copy);
            }
        }
        for (String pane : PANES) {
            boolean opened = false;
            for (Map.Entry<String, Record> entry : recovered.entrySet()) {
                Answer answer = entry.getValue().answer;
                if (!answer.pane.equals(pane)) continue;
                String state = answer.state;
                if (state.equals("loading") || state.equals("answering") || state.equals("paused")) {
                    if (opened) {
                        Record copy = entry.getValue().copy();
                        copy.answer.state = "queued";
                        entry.setValue(copy);
                    }
                    opened = true;
                }
            }
        }
        if (!recovered.equals(records)) {
            long revision = rev + 1;
            for (Map.Entry<String, Record> entry : recovered.entrySet()) {
                if (!entry.getValue().equals(records.get(entry.getKey()))) {
                    entry.getValue().answer.rev = revision;
                    recoveries.add(entry.getKey());
                }
            }
            records.clear();
            records.putAll(recovered);
            rev = revision;
            retryRecoveries();
        }
    }

    /** Python's {@code _valid_record}, for a record storage could decode. */
    private static boolean valid(Record record, String ident) {
        Answer a = record.answer;
        if (a == null || a.text == null || a.state == null || a.pane == null || a.id == null) return false;
        try {
            question(a.question);
        } catch (AnswerException refused) {
            return false;
        }
        if (hasLoneSurrogate(a.text)) return false;
        byte[] raw = utf8(a.text);
        boolean ok = record.seq >= 0 && a.id.equals(ident) && PANES.contains(a.pane) && STATES.contains(a.state)
                && AnswerText.textOk(raw) && raw.length <= AnswerText.MAX_ANSWER_BYTES && a.bytes == raw.length
                && a.rev >= 0 && a.asked >= 0 && label(a.model) && label(a.where)
                && (a.tokens == null || a.tokens >= 0)
                && (a.tps == null || ((a.tps instanceof Long || a.tps instanceof Double) && speed(a.tps)))
                && (a.finish == null || a.finish.equals("stop") || a.finish.equals("length"))
                && (a.error == null || ERROR.matcher(a.error).matches())
                && (a.computerId == null || PC_PANES.contains(a.pane)
                        && LinkProto.unhex(a.computerId, LinkProto.PC_ID_BYTES) != null);
        if (a.state.equals("done")) {
            return ok && a.finish != null && record.finalOffset != null && record.finalOffset >= 0
                    && record.finalOffset <= raw.length;
        }
        return ok && record.finalOffset == null && a.finish == null;
    }

    private void retryRemovals() {
        for (String ident : new ArrayList<>(removals)) {
            try {
                sink.remove(ident);
            } catch (IOException later) {
                continue;
            }
            removals.remove(ident);
        }
    }

    /** Write each pending recovery once; a failure stays pending for the next successful save. */
    private void retryRecoveries() {
        for (Map.Entry<String, Record> entry : records.entrySet()) {
            if (!recoveries.contains(entry.getKey())) continue;
            try {
                sink.write(entry.getValue().copy());
            } catch (IOException later) {
                continue;
            }
            recoveries.remove(entry.getKey());
        }
        recoveries.retainAll(records.keySet());
    }

    private static AnswerException error(String kind, String detail) {
        return new AnswerException(kind, detail);
    }

    private static boolean label(String value) {
        if (value == null || value.codePointCount(0, value.length()) > 64) return false;
        return !hasLoneSurrogate(value);
    }

    private static boolean hasLoneSurrogate(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean speed(Number value) {
        double d = value.doubleValue();
        return d >= 0 && d <= 100_000 && !Double.isNaN(d) && !Double.isInfinite(d);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] question(String value) {
        if (value == null || hasLoneSurrogate(value)) throw error("TextError", "question");
        byte[] raw = utf8(value);
        if (raw.length == 0 || !AnswerText.textOk(raw)) throw error("TextError", "question");
        if (raw.length > AnswerText.MAX_QUESTION_BYTES) throw error("TooLongError", "0");
        return raw;
    }

    private static boolean isFinal(String state) {
        return FINAL.contains(state);
    }

    private Record find(String ident) {
        Record record = ident == null ? null : records.get(ident);
        if (record == null) throw error("StateError", "answer");
        return record.copy();
    }

    private String openId(String pane) {
        String queued = null;
        for (Record record : records.values()) {
            Answer answer = record.answer;
            if (!answer.pane.equals(pane)) continue;
            String state = answer.state;
            if (state.equals("loading") || state.equals("answering") || state.equals("paused")) return answer.id;
            if (queued == null && state.equals("queued")) queued = answer.id;
        }
        return queued;
    }

    /** The stored answer with the queued-to-waiting promotion. */
    private Answer wire(Record record) {
        Answer answer = record.answer.copy();
        if (answer.requestId != null && !AnswerText.validRequestId(answer.requestId)) answer.requestId = null;
        if (answer.state.equals("queued") && answer.id.equals(openId(answer.pane))) answer.state = "waiting";
        return answer;
    }

    /** The answer as shown: a finished length-capped answer is cut at its last complete sentence. */
    private Answer view(Record record) {
        Answer answer = wire(record);
        if (answer.state.equals("done") && "length".equals(answer.finish)) {
            String trimmed = AnswerText.completeSentences(answer.text);
            if (!trimmed.equals(answer.text)) {
                answer.text = trimmed;
                answer.bytes = utf8(trimmed).length;
            }
        }
        return answer;
    }

    private Answer save(Record record) throws IOException {
        Answer answer = record.answer;
        Record previous = records.get(answer.id);
        boolean wasFinal = previous != null && isFinal(previous.answer.state);
        if (!isFinal(answer.state)) {
            answer.endedMs = null;
        } else if (!wasFinal) {
            answer.endedMs = Math.max(0, clockMillis.getAsLong());
        }
        if (!record.equals(previous)) {
            answer.rev = rev + 1;
            sink.write(record.copy());
            records.put(answer.id, record);
            rev++;
            recoveries.remove(answer.id);
        }
        retryRecoveries();
        return wire(record);
    }

    synchronized Answer ask(String pane, String question, String model, String requestId) throws IOException {
        if (!PANES.contains(pane)) throw error("ValueError", "pane");
        if (PC_PANES.contains(pane) && startupNotice != Notice.NONE) throw new NoticeException(startupNotice);
        retryRemovals();
        question(question);
        if (requestId != null && !AnswerText.validRequestId(requestId)) throw error("ValueError", "request_id");
        if (!label(model)) throw error("ValueError", "model");
        int open = 0;
        long seq = 0;
        for (Record row : records.values()) {
            if (!isFinal(row.answer.state)) open++;
            seq = Math.max(seq, row.seq);
        }
        if (open >= MAX_ANSWERS) throw error("FullError", "full");
        String ident = ids.get();
        while (records.containsKey(ident) || held.contains(ident)) ident = ids.get();
        Answer answer = new Answer();
        answer.id = ident;
        answer.pane = pane;
        answer.question = question;
        answer.state = "queued";
        answer.model = model;
        answer.asked = Math.max(0, Math.floorDiv(clockMillis.getAsLong(), 1000L));
        answer.rev = rev + 1;
        answer.requestId = requestId;
        Record record = new Record();
        record.answer = answer;
        record.seq = seq + 1;
        save(record);
        while (records.size() > MAX_ANSWERS) {
            String oldest = null;
            for (Record row : records.values()) {
                if (isFinal(row.answer.state)) {
                    oldest = row.answer.id;
                    break;
                }
            }
            if (oldest == null) break;
            records.remove(oldest);
            held.add(oldest);
            removals.add(oldest);
        }
        retryRemovals();
        return view(record);
    }

    synchronized Answer get(String answerId) {
        Record record = answerId == null ? null : records.get(answerId);
        return record == null ? null : view(record);
    }

    synchronized Answer current(String pane) {
        if (!PANES.contains(pane)) throw error("ValueError", "pane");
        String ident = openId(pane);
        return ident == null ? null : view(records.get(ident));
    }

    synchronized Answer latest(String pane) {
        if (!PANES.contains(pane)) throw error("ValueError", "pane");
        List<Record> rows = new ArrayList<>(records.values());
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).answer.pane.equals(pane)) return view(rows.get(i));
        }
        return null;
    }

    synchronized Snapshot snapshot() {
        List<Record> rows = new ArrayList<>(records.values());
        List<Answer> answers = new ArrayList<>(rows.size());
        for (int i = rows.size() - 1; i >= 0; i--) answers.add(view(rows.get(i)));
        return new Snapshot(rev, answers);
    }

    /**
     * Whether a retained answer carries this request id. A null id is never a match; Python would count
     * every answer without an id, which no caller wants.
     */
    synchronized boolean hasRequestId(String requestId) {
        for (Record row : records.values()) {
            if (requestId != null && requestId.equals(row.answer.requestId)) return true;
        }
        return false;
    }

    /** Start an answer, or fail an extra partial whose saved model does not match. */
    synchronized Answer begin(String answerId, String extraModelId) throws IOException {
        return begin(answerId, extraModelId, null);
    }

    synchronized Answer begin(String answerId, String extraModelId, String computerId) throws IOException {
        Record record = find(answerId);
        if (record.answer.computerId != null && !record.answer.computerId.equals(computerId))
            throw error("StateError", "lease");
        String shown = view(record).state;
        if (!shown.equals("waiting") && !shown.equals("paused")) throw error("StateError", "begin");
        if (extraModelId != null) {
            if (!record.answer.text.isEmpty() && !extraModelId.equals(record.extraModelId)) {
                return finish(answerId, "failed", "model");
            }
            record.extraModelId = extraModelId;
        }
        record.answer.computerId = computerId;
        record.answer.state = "loading";
        return save(record);
    }

    /** Append whole UTF-8 bytes at a byte offset, acknowledge repeats, or finish. */
    synchronized Answer append(String answerId, long offset, byte[] data, boolean done, String finish)
            throws IOException {
        Record record = find(answerId);
        Answer answer = record.answer;
        byte[] raw = utf8(answer.text);
        if (answer.state.equals("done")) {
            if (record.finalOffset != null && offset == record.finalOffset && data != null
                    && Arrays.equals(data, Arrays.copyOfRange(raw, (int) offset, raw.length)) && done
                    && Objects.equals(finish, answer.finish)) {
                return answer;
            }
            throw error("StateError", "done");
        }
        if (!answer.state.equals("loading") && !answer.state.equals("answering")) {
            throw error("StateError", "append");
        }
        if (!AnswerText.textOk(data) || (data.length == 0 && !done)) throw error("TextError", "text");
        String stored = String.valueOf(raw.length);
        if (offset < 0) throw error("OffsetError", stored);
        if (offset == raw.length) {
            if ((long) raw.length + data.length > AnswerText.MAX_ANSWER_BYTES) throw error("TooLongError", stored);
        } else if (offset < raw.length && offset + data.length <= raw.length
                && Arrays.equals(Arrays.copyOfRange(raw, (int) offset, (int) offset + data.length), data) && !done) {
            return answer;
        } else {
            throw error("OffsetError", stored);
        }
        if ((done && !"stop".equals(finish) && !"length".equals(finish)) || (!done && finish != null)) {
            throw error("StateError", "finish");
        }
        answer.text += new String(data, StandardCharsets.UTF_8);
        answer.bytes += data.length;
        if (done) {
            answer.state = "done";
            answer.finish = finish;
            record.finalOffset = offset;
        } else if (data.length > 0) {
            answer.state = "answering";
        }
        return save(record);
    }

    synchronized Answer pause(String answerId) throws IOException {
        Record record = find(answerId);
        if (!record.answer.state.equals("loading") && !record.answer.state.equals("answering")) {
            throw error("StateError", "pause");
        }
        record.answer.state = "paused";
        return save(record);
    }

    synchronized void releaseComputer(String computerId) throws IOException {
        for (Record saved : new ArrayList<>(records.values())) {
            if (!computerId.equals(saved.answer.computerId) || isFinal(saved.answer.state)) continue;
            Record record = saved.copy();
            Answer answer = record.answer;
            answer.computerId = null;
            answer.state = "paused";
            answer.text = "";
            answer.bytes = 0;
            answer.where = "";
            answer.model = "";
            answer.tokens = null;
            answer.tps = null;
            record.extraModelId = null;
            save(record);
        }
    }

    synchronized Answer cancel(String answerId) throws IOException {
        return finish(answerId, "cancelled", null);
    }

    synchronized Answer fail(String answerId, String code) throws IOException {
        Record record = find(answerId);
        if (isFinal(record.answer.state)) throw error("StateError", "fail");
        if (code == null || !ERROR.matcher(code).matches()) throw error("ValueError", "error");
        return finish(answerId, "failed", code);
    }

    private Answer finish(String ident, String state, String code) throws IOException {
        Record record = find(ident);
        if (isFinal(record.answer.state)) throw error("StateError", state);
        record.answer.state = state;
        record.answer.error = code;
        return save(record);
    }

    /**
     * Update supplied display metadata in any state; null leaves a field alone. {@code tps} must be a
     * {@code Long} or a {@code Double}.
     */
    synchronized Answer note(String answerId, String model, String where, Long tokens, Number tps)
            throws IOException {
        Record record = find(answerId);
        if ((model != null && !label(model)) || (where != null && !label(where))
                || (tokens != null && tokens < 0) || (tps != null && !speed(tps))) {
            throw error("ValueError", "metadata");
        }
        // Only immutable boxes are kept, so a caller cannot change stored metadata after the write.
        if (tps != null && !(tps instanceof Long) && !(tps instanceof Double)) {
            throw error("ValueError", "metadata");
        }
        if (model != null) record.answer.model = model;
        if (where != null) record.answer.where = where;
        if (tokens != null) record.answer.tokens = tokens;
        if (tps != null) record.answer.tps = tps;
        return save(record);
    }

    /** Field order used by tests and logs; matches tools/gen_answer_store_vectors.py. */
    static Map<String, Object> fields(Answer a) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", a.id);
        out.put("pane", a.pane);
        out.put("question", a.question);
        out.put("state", a.state);
        out.put("text", a.text);
        out.put("bytes", a.bytes);
        out.put("model", a.model);
        out.put("where", a.where);
        out.put("tokens", a.tokens);
        out.put("tps", a.tps);
        out.put("finish", a.finish);
        out.put("error", a.error);
        out.put("asked", a.asked);
        out.put("rev", a.rev);
        if (a.requestId != null) out.put("request_id", a.requestId);
        if (a.endedMs != null) out.put("ended_ms", a.endedMs);
        return out;
    }
}
