package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

final class AnswerStoreTest {
    private static final HexFormat HEX = HexFormat.of();

    private static final class Harness {
        long step;
        int ids;
        boolean failNext;
        int writes;
        AnswerStore.Record lastWrite;
        final List<String> written = new ArrayList<>();
        final AnswerStore store = new AnswerStore(record -> {
            if (failNext) {
                failNext = false;
                throw new IOException("simulated write failure");
            }
            writes++;
            lastWrite = record;
            written.add(record(record));
        }, () -> 1_800_000_000_000L + step * 1250L, () -> String.format("%012x", ++ids));
    }

    public static void main(String[] args) throws IOException {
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
            harness.written.clear();
            String actual = run(harness, f[0], a);
            if (!actual.equals(expected)) {
                throw new AssertionError("line mismatch: " + line + "\n  got " + actual);
            }
            checkWrites(harness, line, revBefore, writesBefore);
            String actualWrites = String.join("|", harness.written);
            if (!actualWrites.equals(expectedWrites)) {
                throw new AssertionError("written records mismatch: " + line + "\n  got " + actualWrites);
            }
            ops++;
        }
        if (scenarios < 9 || ops < 180) throw new AssertionError("fixture too small: " + scenarios + "/" + ops);
        failedWriteLeavesMemoryUnchanged();
        failedAppendAndNoteLeaveMemoryUnchanged();
        mutableSpeedIsRefused();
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

    /** One Sink write per revision, none for reads or no-op changes, and the write is what memory now holds. */
    private static void checkWrites(Harness h, String line, long revBefore, int writesBefore) {
        long revs = h.store.rev() - revBefore;
        int writes = h.writes - writesBefore;
        if (writes != revs) {
            throw new AssertionError("writes " + writes + " != revisions " + revs + ": " + line);
        }
        if (writes == 0) return;
        AnswerStore.Answer written = h.lastWrite.answer;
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
                case "snapshot": {
                    AnswerStore.Snapshot snap = s.snapshot();
                    StringBuilder out = new StringBuilder("snapshot:").append(snap.rev).append(":[");
                    for (int i = 0; i < snap.answers.size(); i++) {
                        if (i > 0) out.append('|');
                        out.append(answer(snap.answers.get(i)));
                    }
                    return out.append(']').toString();
                }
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
