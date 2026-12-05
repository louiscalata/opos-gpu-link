package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

final class AnswerStoreTest {
    private static final HexFormat HEX = HexFormat.of();

    private static final class Harness {
        long step;
        int ids;
        boolean failNext;
        int writes;
        final List<AnswerStore.Record> opRecords = new ArrayList<>();
        final List<String> written = new ArrayList<>();
        /** What storage holds, by answer id, for the next start-up scan. */
        final Map<String, AnswerStore.Saved> disk = new LinkedHashMap<>();
        final AnswerStore.Sink sink = record -> {
            if (failNext) {
                failNext = false;
                throw new IOException("simulated write failure");
            }
            writes++;
            opRecords.add(record);
            written.add(record(record));
            AnswerStore.Saved before = disk.get(record.answer.id);
            if (before == null || !before.unreadable) {
                disk.put(record.answer.id, AnswerStore.Saved.record(record.answer.id, record.copy()));
            }
        };
        final LongSupplier clock = () -> 1_800_000_000_000L + step * 1250L;
        final Supplier<String> idSource = () -> String.format("%012x", ++ids);
        AnswerStore store = new AnswerStore(sink, clock, idSource);

        /** A fresh scan; storage then moves aside what the scan refused, as Python's Store does. */
        void load() {
            store = AnswerStore.load(sink, clock, idSource, new ArrayList<>(disk.values()));
            for (String id : store.refused()) disk.remove(id);
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> lines = Files.readAllLines(Path.of("tests/fixtures/answer-store-vectors.tsv"),
                StandardCharsets.UTF_8);
        Harness harness = null;
        int ops = 0;
        int scenarios = 0;
        for (String line : lines) {
            if (line.startsWith("#") || line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            if (f[0].equals("scenario")) {
                harness = new Harness();
                scenarios++;
                continue;
            }
            int arrow = indexOf(f, "->");
            String expected = f[arrow + 1];
            if (f.length != arrow + 4 || !f[arrow + 2].equals("=>")) throw new AssertionError("no => in row: " + line);
            String expectedWrites = f[arrow + 3];
            List<String> a = new ArrayList<>();
            for (int i = 2; i < arrow; i++) a.add(f[i]);
            harness.step = Long.parseLong(f[1]);
            long revBefore = harness.store.rev();
            int writesBefore = harness.writes;
            List<String> pendingBefore = harness.store.pendingRecoveries();
            harness.written.clear();
            harness.opRecords.clear();
            String actual = run(harness, f[0], a);
            if (!actual.equals(expected)) {
                throw new AssertionError("line mismatch: " + line + "\n  got " + actual);
            }
            if (!f[0].equals("load")) checkWrites(harness, line, revBefore, writesBefore, pendingBefore);
            String actualWrites = String.join("|", harness.written);
            if (!actualWrites.equals(expectedWrites)) {
                throw new AssertionError("written records mismatch: " + line + "\n  got " + actualWrites);
            }
            ops++;
        }
        if (scenarios < 18 || ops < 300) throw new AssertionError("fixture too small: " + scenarios + "/" + ops);
        failedWriteLeavesMemoryUnchanged();
        failedAppendAndNoteLeaveMemoryUnchanged();
        mutableSpeedIsRefused();
        noticeStrings();
        if (new Harness().store.hasRequestId(null)) throw new AssertionError("a null request id matched");
        System.out.println("AnswerStoreTest OK (" + scenarios + " scenarios, " + ops + " operations)");
    }

    private static void failedWriteLeavesMemoryUnchanged() throws IOException {
        Harness h = new Harness();
        AnswerStore.Answer asked = h.store.ask("gpu", "Question", "Model", null);
        long rev = h.store.rev();
        h.failNext = true;
        try {
            h.store.begin(asked.id, null);
            throw new AssertionError("write failure did not propagate");
        } catch (IOException expected) {
            // The store must not change.
        }
        if (h.store.rev() != rev || !h.store.get(asked.id).state.equals("waiting")) {
            throw new AssertionError("failed write changed memory");
        }
        h.store.get(asked.id).text = "changed outside";
        if (!h.store.get(asked.id).text.isEmpty()) throw new AssertionError("returned answer is not a copy");
    }

    /**
     * One Sink write per revision plus one per recovery write that stopped pending (less one when the save
     * was of a pending record), none for reads or no-op changes, and a revision's own write comes first and
     * is what memory now holds.
     */
    private static void checkWrites(Harness h, String line, long revBefore, int writesBefore,
            List<String> pendingBefore) {
        long revs = h.store.rev() - revBefore;
        int retried = pendingBefore.size() - h.store.pendingRecoveries().size();
        int writes = h.writes - writesBefore;
        // A save of a pending record itself clears it with its own write, so it adds no retry write.
        boolean selfSave = revs > 0 && writes == revs + retried - 1
                && pendingBefore.contains(h.opRecords.get(0).answer.id);
        if (retried < 0 || (writes != revs + retried && !selfSave)) {
            throw new AssertionError("writes " + writes + " != revisions " + revs + " + retries " + retried + ": "
                    + line);
        }
        if (revs == 0) return;
        AnswerStore.Answer written = h.opRecords.get(0).answer;
        if (written.rev != h.store.rev()) throw new AssertionError("last write is not the newest revision: " + line);
        for (AnswerStore.Answer kept : h.store.snapshot().answers) {
            if (kept.id.equals(written.id) && kept.rev == written.rev) return; // shown state may differ: queued shows as waiting
        }
        throw new AssertionError("last write is not in memory: " + line);
    }

    private static void failedAppendAndNoteLeaveMemoryUnchanged() throws IOException {
        Harness h = new Harness();
        AnswerStore.Answer asked = h.store.ask("gpu", "Question", "Model", null);
        h.store.begin(asked.id, null);
        h.store.append(asked.id, 0, "Hello. ".getBytes(StandardCharsets.UTF_8), false, null);
        AnswerStore.Snapshot before = h.store.snapshot();
        int writes = h.writes;
        h.failNext = true;
        try {
            h.store.append(asked.id, 7, "More.".getBytes(StandardCharsets.UTF_8), true, "stop");
            throw new AssertionError("append write failure did not propagate");
        } catch (IOException expected) {
            // The store must not change.
        }
        h.failNext = true;
        try {
            h.store.note(asked.id, "Other", "here", 5L, 2.5);
            throw new AssertionError("note write failure did not propagate");
        } catch (IOException expected) {
            // The store must not change.
        }
        AnswerStore.Snapshot after = h.store.snapshot();
        if (after.rev != before.rev || !after.answers.equals(before.answers) || h.writes != writes) {
            throw new AssertionError("failed append or note changed memory");
        }
    }

    private static void mutableSpeedIsRefused() throws IOException {
        Harness h = new Harness();
        AnswerStore.Answer asked = h.store.ask("gpu", "Question", "Model", null);
        try {
            h.store.note(asked.id, null, null, null, new java.util.concurrent.atomic.AtomicLong(3));
            throw new AssertionError("mutable tps was accepted");
        } catch (AnswerStore.AnswerException expected) {
            if (!expected.kind.equals("ValueError")) throw new AssertionError("wrong error " + expected.kind);
        }
    }

    private static int indexOf(String[] f, String value) {
        for (int i = 0; i < f.length; i++) if (f[i].equals(value)) return i;
        throw new AssertionError("no -> in row");
    }

    private static String str(String v) {
        if (v.equals("null")) return null;
        if (!v.startsWith("s")) throw new AssertionError("not a string: " + v);
        byte[] raw = HEX.parseHex(v.substring(1));
        char[] chars = new char[raw.length / 2];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) (((raw[2 * i] & 0xff) << 8) | (raw[2 * i + 1] & 0xff));
        }
        return new String(chars);
    }

    private static Long longOrNull(String v) {
        return v.equals("null") ? null : Long.parseLong(v);
    }

    private static Number number(String v) {
        if (v.equals("null")) return null;
        if (v.startsWith("f")) return Double.longBitsToDouble(Long.parseUnsignedLong(v.substring(1), 16));
        return Long.parseLong(v);
    }

    private static String run(Harness h, String op, List<String> a) {
        AnswerStore s = h.store;
        try {
            switch (op) {
                case "fail_write":
                    h.failNext = true;
                    return "ok";
                case "saved": {
                    String id = str(a.get(0));
                    String what = a.get(1);
                    if (what.equals("damaged")) {
                        h.disk.put(id, AnswerStore.Saved.damaged(id));
                    } else if (what.equals("unreadable")) {
                        h.disk.put(id, AnswerStore.Saved.unreadable(id));
                    } else {
                        h.disk.put(id, AnswerStore.Saved.record(id, parseRecord(what.substring("record:".length()))));
                    }
                    return "ok";
                }
                case "load":
                    h.load();
                    return "loaded:" + scalar(pythonNotice(h.store.startupNotice())) + ":" + snapshot(h.store.snapshot());
                case "ask":
                    return show(s.ask(str(a.get(0)), str(a.get(1)), str(a.get(2)), str(a.get(3))));
                case "begin":
                    return show(s.begin(str(a.get(0)), str(a.get(1))));
                case "append":
                    return show(s.append(str(a.get(0)), Long.parseLong(a.get(1)), HEX.parseHex(a.get(2).substring(1)),
                            Boolean.parseBoolean(a.get(3)), str(a.get(4))));
                case "note":
                    return show(s.note(str(a.get(0)), str(a.get(1)), str(a.get(2)), longOrNull(a.get(3)),
                            number(a.get(4))));
                case "get":
                    return show(s.get(str(a.get(0))));
                case "current":
                    return show(s.current(str(a.get(0))));
                case "latest":
                    return show(s.latest(str(a.get(0))));
                case "has_request_id":
                    return String.valueOf(s.hasRequestId(str(a.get(0))));
                case "pause":
                    return show(s.pause(str(a.get(0))));
                case "cancel":
                    return show(s.cancel(str(a.get(0))));
                case "fail":
                    return show(s.fail(str(a.get(0)), str(a.get(1))));
                case "snapshot":
                    return snapshot(s.snapshot());
                case "rev":
                    return String.valueOf(s.rev());
                default:
                    throw new AssertionError("unknown op " + op);
            }
        } catch (AnswerStore.AnswerException e) {
            return "error:" + e.kind + ":" + e.detail;
        } catch (IOException e) {
            return "error:OSError:";
        }
    }

    /** The Python service's wording of each notice, as the vectors record it. */
    private static String pythonNotice(AnswerStore.Notice notice) {
        switch (notice) {
            case UNREADABLE:
                return "The phone could not read a saved answer. Restore access and restart AI mode.";
            case DAMAGED:
                return "A saved answer was damaged and moved aside. Restart AI mode to continue.";
            default:
                return "";
        }
    }

    /** The Play wording lives in strings.xml, one resource per notice. */
    private static void noticeStrings() throws Exception {
        if (AnswerStore.Notice.UNREADABLE.resource != R.string.answer_store_unreadable
                || AnswerStore.Notice.DAMAGED.resource != R.string.answer_store_damaged
                || AnswerStore.Notice.NONE.resource != 0) {
            throw new AssertionError("notice resources");
        }
        String unreadable = TestStrings.string("answer_store_unreadable");
        String damaged = TestStrings.string("answer_store_damaged");
        if (!unreadable.equals("Could not read a saved answer. New questions to computer models are blocked.")
                || !damaged.equals("A saved answer could not be used. New questions to computer models are blocked.")) {
            throw new AssertionError("notice strings: " + unreadable + " / " + damaged);
        }
    }

    private static String snapshot(AnswerStore.Snapshot snap) {
        StringBuilder out = new StringBuilder("snapshot:").append(snap.rev).append(":[");
        for (int i = 0; i < snap.answers.size(); i++) {
            if (i > 0) out.append('|');
            out.append(answer(snap.answers.get(i)));
        }
        return out.append(']').toString();
    }

    /** The inverse of {@link #record(AnswerStore.Record)}. */
    private static AnswerStore.Record parseRecord(String text) {
        String[] parts = text.split(";");
        String body = parts[0];
        if (!body.startsWith("{") || !body.endsWith("}")) throw new AssertionError("bad record " + text);
        Map<String, String> f = new LinkedHashMap<>();
        for (String pair : body.substring(1, body.length() - 1).split(",")) {
            int eq = pair.indexOf('=');
            f.put(pair.substring(0, eq), pair.substring(eq + 1));
        }
        AnswerStore.Answer a = new AnswerStore.Answer();
        a.id = str(f.remove("id"));
        a.pane = str(f.remove("pane"));
        a.question = str(f.remove("question"));
        a.state = str(f.remove("state"));
        a.text = str(f.remove("text"));
        a.bytes = Long.parseLong(f.remove("bytes"));
        a.model = str(f.remove("model"));
        a.where = str(f.remove("where"));
        a.tokens = longOrNull(f.remove("tokens"));
        a.tps = number(f.remove("tps"));
        a.finish = str(f.remove("finish"));
        a.error = str(f.remove("error"));
        a.asked = Long.parseLong(f.remove("asked"));
        a.rev = Long.parseLong(f.remove("rev"));
        if (f.containsKey("request_id")) a.requestId = str(f.remove("request_id"));
        if (f.containsKey("ended_ms")) a.endedMs = Long.parseLong(f.remove("ended_ms"));
        if (!f.isEmpty()) throw new AssertionError("unknown answer fields " + f.keySet());
        AnswerStore.Record r = new AnswerStore.Record();
        r.answer = a;
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            String key = parts[i].substring(0, eq);
            String value = parts[i].substring(eq + 1);
            switch (key) {
                case "final_offset":
                    r.finalOffset = longOrNull(value);
                    break;
                case "seq":
                    r.seq = Long.parseLong(value);
                    break;
                case "extra_model_id":
                    r.extraModelId = str(value);
                    break;
                default:
                    throw new AssertionError("unknown record field " + key);
            }
        }
        return r;
    }

    private static String show(AnswerStore.Answer answer) {
        return answer == null ? "null" : "answer:" + answer(answer);
    }

    private static String answer(AnswerStore.Answer answer) {
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : AnswerStore.fields(answer).entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append(e.getKey()).append('=').append(scalar(e.getValue()));
        }
        return out.append('}').toString();
    }

    /** A Sink record in the generator's format: answer fields, then the record's own fields. */
    private static String record(AnswerStore.Record r) {
        String out = answer(r.answer) + ";final_offset=" + scalar(r.finalOffset) + ";seq=" + scalar(r.seq);
        return r.extraModelId == null ? out : out + ";extra_model_id=" + scalar(r.extraModelId);
    }

    private static String scalar(Object v) {
        if (v == null) return "null";
        if (v instanceof Double) return String.format("f%016x", Double.doubleToRawLongBits((Double) v));
        if (v instanceof Number) return v.toString();
        String text = (String) v;
        byte[] raw = new byte[text.length() * 2];
        for (int i = 0; i < text.length(); i++) {
            raw[2 * i] = (byte) (text.charAt(i) >> 8);
            raw[2 * i + 1] = (byte) text.charAt(i);
        }
        return "s" + HEX.formatHex(raw);
    }
}
