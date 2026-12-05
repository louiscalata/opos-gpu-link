package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class AnswerReportsTest {
    public static void main(String[] args) throws Exception {
        Path testRoot = Path.of(".build-tmp");
        Files.createDirectories(testRoot);
        Path directory = Files.createTempDirectory(testRoot, "answer-reports-test-");
        Path file = directory.resolve(AnswerReports.FILE_NAME);
        try {
            AnswerReports reports = new AnswerReports(file.toFile());
            check(reports.list().isEmpty());
            String answer = "A \"quote\", slash \\, newline\n, tab\t, snowman ☃";
            check(reports.append(new AnswerReports.Report(123L, "phone", "id-1", "Model ☃",
                    "Other", "A note\nwith a quote \"", answer)));
            check(!reports.append(new AnswerReports.Report(124L, "phone", "id-1", "Model ☃",
                    "Other", "again", answer)));
            equal(1, reports.list().size());
            check(reports.contains("phone", "id-1"));
            check(!reports.contains("gpu", "id-1"));
            equal(1, Files.readAllLines(file, StandardCharsets.UTF_8).size());
            AnswerReports.Report saved = new AnswerReports(file.toFile()).list().get(0);
            equal(123L, saved.time);
            equal("Model ☃", saved.model);
            equal("A note\nwith a quote \"", saved.note);
            equal(answer, saved.answer);

            String longNote = "n".repeat(AnswerReports.MAX_NOTE_CHARS + 20);
            String longAnswer = "a".repeat(AnswerReports.MAX_ANSWER_CHARS - 1) + "😀more";
            reports.append(new AnswerReports.Report(125L, "gpu", "id-2", "Model", "Other",
                    longNote, longAnswer));
            saved = new AnswerReports(file.toFile()).list().get(1);
            equal(AnswerReports.MAX_NOTE_CHARS, saved.note.length());
            equal(AnswerReports.MAX_ANSWER_CHARS - 1, saved.answer.length());
            try {
                new AnswerReports.Report(126L, "phone", "x".repeat(129), "Model",
                        "Other", "", "answer");
                throw new AssertionError("overlong identity was accepted");
            } catch (IllegalArgumentException expected) { }

            for (int i = 0; i < AnswerReports.MAX_REPORTS + 4; i++) {
                reports.append(new AnswerReports.Report(200L + i, "phone", "id-" + (i + 3),
                        "Model", "Other", "", "answer"));
            }
            equal(AnswerReports.MAX_REPORTS, reports.list().size());
            equal(AnswerReports.MAX_REPORTS, Files.readAllLines(file, StandardCharsets.UTF_8).size());
            check(!reports.contains("phone", "id-1"));
            equal("id-7", reports.list().get(0).answerId);
            equal("id-206", reports.list().get(AnswerReports.MAX_REPORTS - 1).answerId);
            equal(AnswerReports.MAX_REPORTS, new AnswerReports(file.toFile()).list().size());

            Files.writeString(file, "broken\n" + Files.readString(file, StandardCharsets.UTF_8),
                    StandardCharsets.UTF_8);
            equal(AnswerReports.MAX_REPORTS, new AnswerReports(file.toFile()).list().size());
            reports.clear();
            check(reports.list().isEmpty());
            check(!Files.exists(file));
            check(new AnswerReports(file.toFile()).list().isEmpty());
        } finally {
            if (Files.exists(file)) Files.delete(file);
            Files.delete(directory);
        }
        System.out.println("AnswerReportsTest: OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError(wanted + " != " + actual);
    }
}
