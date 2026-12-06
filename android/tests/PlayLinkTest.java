package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Replays phone-service {@code LinkApi} vectors against {@link PlayLink}, with no computer link and
 * no phone model. The generator is {@code tools/gen_play_link_vectors.py}.
 */
final class PlayLinkTest {
    private static final class Harness {
        long step;
        int ids;
        final AnswerStore.Sink sink = record -> { };
        final java.util.function.LongSupplier clock = () -> 1_800_000_000_000L + step * 1250L;
        final java.util.function.Supplier<String> idSource = () -> String.format(Locale.ROOT, "%012x", ++ids);
        final List<AnswerStore.Saved> disk = new ArrayList<>();
        AnswerStore store = new AnswerStore(sink, clock, idSource);
        /** Opens on first use, so damaged and reload rows must come before the link reads the store. */
        final AnswerHost host = new AnswerHost(() -> store);
        final PlayLink link = new PlayLink(host, "b0070000", "0123456789abcdef0123456789abcdef");
    }

    public static void main(String[] args) throws Exception {
        List<String> lines = Files.readAllLines(Path.of("tests/fixtures/play-link-vectors.tsv"),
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
            harness.step = Integer.parseInt(f[1]);
            String shown;
            if (f[0].equals("damaged")) {
                harness.disk.add(AnswerStore.Saved.damaged((String) parse(f[2])));
            } else if (f[0].equals("reload")) {
                harness.store = AnswerStore.load(harness.sink, harness.clock, harness.idSource, harness.disk);
                shown = String.valueOf(harness.store.startupNotice() != AnswerStore.Notice.NONE);
                if (!shown.equals(f[3])) throw new AssertionError(line + "\n got " + shown);
            } else if (f[0].equals("snapshot")) {
                shown = canon(withoutNotice(harness, harness.link.snapshot()));
                if (!shown.equals(f[3])) throw new AssertionError(line + "\n got " + shown);
            } else if (f[0].equals("post")) {
                PlayLink.Reply reply = harness.link.post(parse(f[2]));
                Map<String, Object> body = reply.status == 200 ? withoutNotice(harness, reply.body) : reply.body;
                shown = reply.status + "\t" + canon(body);
                if (!shown.equals(f[4] + "\t" + f[5])) throw new AssertionError(line + "\n got " + shown);
            } else if (f[0].equals("store")) {
                Object[] call = ((List<?>) parse(f[2])).toArray();
                try {
                    apply(harness.store, call);
                    shown = "ok";
                } catch (AnswerStore.AnswerException | IOException error) {
                    shown = "error:" + (error instanceof IOException ? "OSError" : ((AnswerStore.AnswerException) error).kind);
                }
                if (!shown.equals(f[4])) throw new AssertionError(line + "\n got " + shown);
            } else {
                throw new AssertionError(line);
            }
            ops++;
        }
        noticeAndCheckAgain();
        lanesCanUseTheLinkWhileStopping();
        System.out.println("PlayLinkTest: " + scenarios + " scenarios, " + ops + " operations OK");
    }

    /** Python has no {@code answers_notice}; check it against the store, then compare the rest. */
    private static Map<String, Object> withoutNotice(Harness harness, Map<String, Object> body) {
        AnswerStore.Notice notice = harness.store.startupNotice();
        Object shown = body.get("answers_notice");
        Object expected = notice == AnswerStore.Notice.NONE ? null
                : Collections.singletonMap("kind", notice == AnswerStore.Notice.UNREADABLE ? "unreadable" : "damaged");
        if (expected == null ? shown != null : !expected.equals(shown)) {
            throw new AssertionError("answers_notice " + shown + " for " + notice);
        }
        Map<String, Object> rest = new LinkedHashMap<>(body);
        rest.remove("answers_notice");
        return rest;
    }

    /** The recovery step through the link: a failed check says so, and a clean scan clears the notice. */
    private static void noticeAndCheckAgain() throws IOException {
        AnswerStore.Sink sink = record -> { };
        int[] opens = {0};
        AnswerHost host = new AnswerHost(() -> {
            opens[0]++;
            if (opens[0] == 1) {
                return AnswerStore.load(sink, () -> 0L, () -> "0000000000b1",
                        Collections.singletonList(AnswerStore.Saved.unreadable("0000000000aa")));
            }
            if (opens[0] == 2) throw new IOException("keystore busy");
            return AnswerStore.load(sink, () -> 0L, () -> "0000000000b2", new ArrayList<>());
        });
        PlayLink link = new PlayLink(host, "b", "e");
        if (!Collections.singletonMap("kind", "unreadable").equals(link.snapshot().get("answers_notice"))) {
            throw new AssertionError("snapshot should carry the unreadable notice");
        }
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("action", PlayLink.CHECK_ANSWERS);
        PlayLink.Reply still = link.post(check);
        // PlayAiLink's copy of the code into ApiException needs org.json, so it is not host-tested.
        if (still.status != 409 || !PlayLink.STILL_BLOCKED.equals(still.code())
                || PairingPrompt.actionRefusalResource(PlayLink.CHECK_ANSWERS, still.code())
                != R.string.answer_store_still_blocked) {
            throw new AssertionError("a failed check should say the answers are still blocked: " + canon(still.body));
        }
        PlayLink.Reply clear = link.post(check);
        if (clear.status != 200 || !clear.code().isEmpty() || clear.body.containsKey("answers_notice")) {
            throw new AssertionError("a clean scan should clear the notice: " + canon(clear.body));
        }
        PlayLink.Reply again = link.post(check);
        if (again.status != 200 || opens[0] != 3) throw new AssertionError("a clear store is not scanned again");
    }

    /** Lanes may call into the link while Check again stops them; the check must not hold its lock. */
    private static void lanesCanUseTheLinkWhileStopping() throws Exception {
        AnswerStore.Sink sink = record -> { };
        int[] opens = {0};
        PlayLink[] link = new PlayLink[1];
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AnswerHost host = new AnswerHost(() -> {
            opens[0]++;
            return AnswerStore.load(sink, () -> 0L, () -> "0000000000c" + opens[0], opens[0] == 1
                    ? Collections.singletonList(AnswerStore.Saved.unreadable("0000000000aa")) : new ArrayList<>());
        }, new AnswerHost.Lanes() {
            @Override
            public void stop() throws IOException {
                Thread lane = new Thread(() -> {
                    try {
                        link[0].snapshot();
                        events.add("lane snapshot");
                    } catch (IOException e) {
                        events.add("lane failed");
                    }
                });
                lane.start();
                try {
                    lane.join(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                if (lane.isAlive()) throw new IOException("the lane could not use the link");
            }

            @Override
            public void resume(boolean replaced) {
                events.add(replaced ? "resume replaced" : "resume");
            }
        });
        link[0] = new PlayLink(host, "b", "e");
        link[0].snapshot();
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("action", PlayLink.CHECK_ANSWERS);
        PlayLink.Reply[] reply = new PlayLink.Reply[1];
        Thread poster = new Thread(() -> reply[0] = link[0].post(check));
        poster.start();
        poster.join(10000);
        if (poster.isAlive()) throw new AssertionError("Check again held the link's lock while the lanes stopped");
        if (reply[0].status != 200 || !events.equals(java.util.Arrays.asList("lane snapshot", "resume replaced"))) {
            throw new AssertionError("the lane should use the link and the check should clear: " + events);
        }
    }

    private static void apply(AnswerStore store, Object[] call) throws IOException {
        String verb = (String) call[0];
        if (verb.equals("ask")) {
            store.ask((String) call[1], (String) call[2], (String) call[3], (String) call[4]);
        } else if (verb.equals("begin")) {
            store.begin((String) call[1], (String) call[2]);
        } else if (verb.equals("append")) {
            store.append((String) call[1], ((Number) call[2]).longValue(),
                    ((String) call[3]).getBytes(StandardCharsets.UTF_8),
                    (Boolean) call[4], (String) call[5]);
        } else if (verb.equals("note")) {
            Long tokens = call[4] == null ? null : ((Number) call[4]).longValue();
            Number tps = (Number) call[5];
            store.note((String) call[1], (String) call[2], (String) call[3], tokens, tps);
        } else if (verb.equals("fail")) {
            store.fail((String) call[1], (String) call[2]);
        } else if (verb.equals("cancel")) {
            store.cancel((String) call[1]);
        } else {
            throw new AssertionError(verb);
        }
    }

    /** Minimal JSON reader for the vectors' args (maps, lists, strings, ints, bools, null). */
    private static Object parse(String text) {
        return new Reader(text).value();
    }

    private static final class Reader {
        final String text;
        int i;

        Reader(String text) {
            this.text = text;
        }

        Object value() {
            skip();
            char c = text.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't') return literal("true", Boolean.TRUE);
            if (c == 'f') return literal("false", Boolean.FALSE);
            if (c == 'n') return literal("null", null);
            return number();
        }

        private Map<String, Object> object() {
            i++;
            Map<String, Object> out = new LinkedHashMap<>();
            skip();
            if (text.charAt(i) == '}') {
                i++;
                return out;
            }
            while (true) {
                String key = string();
                skip();
                if (text.charAt(i++) != ':') throw new AssertionError(":");
                out.put(key, value());
                skip();
                char c = text.charAt(i++);
                if (c == '}') return out;
                if (c != ',') throw new AssertionError(",");
                skip();
            }
        }

        private List<Object> array() {
            i++;
            List<Object> out = new ArrayList<>();
            skip();
            if (text.charAt(i) == ']') {
                i++;
                return out;
            }
            while (true) {
                out.add(value());
                skip();
                char c = text.charAt(i++);
                if (c == ']') return out;
                if (c != ',') throw new AssertionError(",");
                skip();
            }
        }

        private String string() {
            if (text.charAt(i++) != '"') throw new AssertionError("\"");
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = text.charAt(i++);
                if (c == '"') return out.toString();
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char e = text.charAt(i++);
                if (e == 'u') {
                    out.append((char) Integer.parseInt(text.substring(i, i + 4), 16));
                    i += 4;
                } else if (e == 'n') out.append('\n');
                else if (e == 't') out.append('\t');
                else if (e == 'r') out.append('\r');
                else if (e == 'b') out.append('\b');
                else if (e == 'f') out.append('\f');
                else out.append(e);
            }
        }

        private Object number() {
            int start = i;
            if (text.charAt(i) == '-') i++;
            while (i < text.length() && Character.isDigit(text.charAt(i))) i++;
            boolean fraction = false;
            if (i < text.length() && text.charAt(i) == '.') {
                fraction = true;
                i++;
                while (i < text.length() && Character.isDigit(text.charAt(i))) i++;
            }
            if (i < text.length() && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
                fraction = true;
                i++;
                if (text.charAt(i) == '+' || text.charAt(i) == '-') i++;
                while (i < text.length() && Character.isDigit(text.charAt(i))) i++;
            }
            String raw = text.substring(start, i);
            if (fraction) return Double.valueOf(raw);
            return Long.valueOf(raw);
        }

        private Object literal(String word, Object value) {
            if (!text.startsWith(word, i)) throw new AssertionError(word);
            i += word.length();
            return value;
        }

        private void skip() {
            while (i < text.length() && text.charAt(i) <= ' ') i++;
        }
    }

    /** Canonical JSON matching Python {@code json.dumps(..., sort_keys=True, separators=(',', ':'), ensure_ascii=True)}. */
    static String canon(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof Number) {
            Number number = (Number) value;
            if (number instanceof Double || number instanceof Float) {
                String shown = Double.toString(number.doubleValue());
                if (shown.contains("E")) throw new AssertionError("exponent form differs from Python: " + shown);
                out.append(shown);
            } else {
                out.append(number.longValue());
            }
        } else if (value instanceof String) {
            out.append('"');
            for (int i = 0; i < ((String) value).length(); i++) {
                char c = ((String) value).charAt(i);
                if (c == '"' || c == '\\') out.append('\\').append(c);
                else if (c == '\b') out.append("\\b");
                else if (c == '\f') out.append("\\f");
                else if (c == '\n') out.append("\\n");
                else if (c == '\r') out.append("\\r");
                else if (c == '\t') out.append("\\t");
                else if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                else if (c > 0x7f) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                else out.append(c);
            }
            out.append('"');
        } else if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) out.append(',');
                first = false;
                write(out, item);
            }
            out.append(']');
        } else if (value instanceof Map) {
            out.append('{');
            List<String> keys = new ArrayList<>();
            for (Object key : ((Map<?, ?>) value).keySet()) keys.add((String) key);
            Collections.sort(keys);
            boolean first = true;
            for (String key : keys) {
                if (!first) out.append(',');
                first = false;
                write(out, key);
                out.append(':');
                write(out, ((Map<?, ?>) value).get(key));
            }
            out.append('}');
        } else {
            throw new AssertionError(value.getClass());
        }
    }
}
