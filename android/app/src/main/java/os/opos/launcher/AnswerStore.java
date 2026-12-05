// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The answer store from phone-service {@code opos.ai_answers.AnswerStore}, for the Play build's in-app link
 * service. This part keeps answers in memory and sends every change through a {@link Sink} first, so a
 * failed write leaves memory unchanged. Encrypted on-disk records, the start-up scan, and recovery come in a
 * later part.
 *
 * <p>Waiting is derived, never stored: a pane's oldest queued answer waits only when the pane has no
 * loading, answering, or paused answer. Revisions rise once per change, and an answer's {@code rev} is the
 * store revision when it last changed. Methods are synchronized; returned answers are copies.
 */
final class AnswerStore {
    static final List<String> PANES = Collections.unmodifiableList(
            Arrays.asList("phone", "gpu", "g1", "g2", "g3", "m1", "m2", "m3", "m4"));
    static final List<String> FINAL = Collections.unmodifiableList(Arrays.asList("done", "failed", "cancelled"));
    static final int MAX_ANSWERS = 50;
    private static final Pattern ERROR = Pattern.compile("[a-z0-9_-]{1,32}");

    /** Receives each changed record before memory changes; throwing leaves the store unchanged. */
    interface Sink {
        void write(Record record) throws IOException;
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
                    && Objects.equals(requestId, o.requestId) && Objects.equals(endedMs, o.endedMs);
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
    private long rev;

    AnswerStore(Sink sink, LongSupplier clockMillis, Supplier<String> ids) {
        this.sink = sink;
        this.clockMillis = clockMillis;
        this.ids = ids;
    }

    synchronized long rev() {
        return rev;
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
        }
        return wire(record);
    }

    synchronized Answer ask(String pane, String question, String model, String requestId) throws IOException {
        if (!PANES.contains(pane)) throw error("ValueError", "pane");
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
        while (records.containsKey(ident)) ident = ids.get();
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
        }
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
        Record record = find(answerId);
        String shown = view(record).state;
        if (!shown.equals("waiting") && !shown.equals("paused")) throw error("StateError", "begin");
        if (extraModelId != null) {
            if (!record.answer.text.isEmpty() && !extraModelId.equals(record.extraModelId)) {
                return finish(answerId, "failed", "model");
            }
            record.extraModelId = extraModelId;
        }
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
