package os.opos.launcher;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded JSON-lines reports in the app's private files directory. */
final class AnswerReports {
    static final String FILE_NAME = "answer-reports.jsonl";
    static final int MAX_REPORTS = 200;
    static final int MAX_NOTE_CHARS = 500;
    static final int MAX_ANSWER_CHARS = 4_000;

    static final class Report {
        final long time;
        final String pane, answerId, model, reason, note, answer;

        Report(long time, String pane, String answerId, String model, String reason,
               String note, String answer) {
            if (time < 0 || pane == null || pane.isEmpty() || pane.length() > 80
                    || answerId == null || answerId.isEmpty() || answerId.length() > 128
                    || reason == null || reason.isEmpty()) {
                throw new IllegalArgumentException("Missing report field");
            }
            this.time = time;
            this.pane = pane;
            this.answerId = answerId;
            this.model = limit(model, 200);
            this.reason = limit(reason, 100);
            this.note = limit(note, MAX_NOTE_CHARS);
            this.answer = limit(answer, MAX_ANSWER_CHARS);
        }
    }

    private final File file;
    private final List<Report> reports = new ArrayList<>();

    AnswerReports(File file) throws IOException {
        this.file = file;
        if (!file.exists()) return;
        try (BufferedReader input = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = input.readLine()) != null) {
                Report report = decode(line);
                if (report == null) continue;
                reports.add(report);
                if (reports.size() > MAX_REPORTS) reports.remove(0);
            }
        }
    }

    List<Report> list() {
        return Collections.unmodifiableList(new ArrayList<>(reports));
    }

    boolean contains(String pane, String answerId) {
        if (answerId == null || answerId.isEmpty()) return false;
        for (Report report : reports) {
            if (report.pane.equals(pane) && report.answerId.equals(answerId)) return true;
        }
        return false;
    }

    boolean append(Report report) throws IOException {
        if (contains(report.pane, report.answerId)) return false;
        List<Report> next = new ArrayList<>(reports);
        next.add(report);
        if (next.size() > MAX_REPORTS) next.remove(0);
        write(next);
        reports.clear();
        reports.addAll(next);
        return true;
    }

    void clear() throws IOException {
        Files.deleteIfExists(file.toPath());
        reports.clear();
    }

    private void write(List<Report> next) throws IOException {
        File temporary = File.createTempFile("answer-reports-", ".tmp", file.getParentFile());
        try {
            try (BufferedWriter output = Files.newBufferedWriter(temporary.toPath(),
                    StandardCharsets.UTF_8)) {
                for (Report report : next) {
                    output.write(encode(report));
                    output.newLine();
                }
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    private static String encode(Report report) {
        return "{\"time\":" + report.time + ",\"pane\":" + quoted(report.pane)
                + ",\"answerId\":" + quoted(report.answerId) + ",\"model\":"
                + quoted(report.model) + ",\"reason\":" + quoted(report.reason)
                + ",\"note\":" + quoted(report.note) + ",\"answer\":"
                + quoted(report.answer) + "}";
    }

    private static String quoted(String value) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') result.append('\\').append(c);
            else if (c < 0x20) {
                result.append("\\u");
                for (int shift = 12; shift >= 0; shift -= 4) {
                    result.append("0123456789abcdef".charAt((c >> shift) & 15));
                }
            } else result.append(c);
        }
        return result.append('"').toString();
    }

    private static Report decode(String line) {
        try {
            Reader reader = new Reader(line);
            reader.expect("{\"time\":");
            long time = reader.number();
            reader.expect(",\"pane\":");
            String pane = reader.string();
            reader.expect(",\"answerId\":");
            String answerId = reader.string();
            reader.expect(",\"model\":");
            String model = reader.string();
            reader.expect(",\"reason\":");
            String reason = reader.string();
            reader.expect(",\"note\":");
            String note = reader.string();
            reader.expect(",\"answer\":");
            String answer = reader.string();
            reader.expect("}");
            if (!reader.done() || pane.length() > 80 || answerId.length() > 128
                    || model.length() > 200 || reason.length() > 100
                    || note.length() > MAX_NOTE_CHARS || answer.length() > MAX_ANSWER_CHARS) {
                return null;
            }
            return new Report(time, pane, answerId, model, reason, note, answer);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String limit(String value, int max) {
        if (value == null) return "";
        int end = Math.min(value.length(), max);
        if (end > 0 && end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }

    private static final class Reader {
        final String input;
        int at;

        Reader(String input) { this.input = input; }

        void expect(String text) {
            if (!input.startsWith(text, at)) throw new IllegalArgumentException();
            at += text.length();
        }

        long number() {
            int start = at;
            while (at < input.length() && Character.isDigit(input.charAt(at))) at++;
            if (start == at) throw new IllegalArgumentException();
            return Long.parseLong(input.substring(start, at));
        }

        String string() {
            expect("\"");
            StringBuilder value = new StringBuilder();
            while (at < input.length()) {
                char c = input.charAt(at++);
                if (c == '"') return value.toString();
                if (c < 0x20) throw new IllegalArgumentException();
                if (c != '\\') {
                    value.append(c);
                    continue;
                }
                if (at >= input.length()) throw new IllegalArgumentException();
                c = input.charAt(at++);
                if (c == '"' || c == '\\' || c == '/') value.append(c);
                else if (c == 'u') {
                    if (at + 4 > input.length()) throw new IllegalArgumentException();
                    value.append((char) Integer.parseInt(input.substring(at, at + 4), 16));
                    at += 4;
                } else throw new IllegalArgumentException();
            }
            throw new IllegalArgumentException();
        }

        boolean done() { return at == input.length(); }
    }
}
