package os.opos.launcher;

final class ReportEmailTest {
    public static void main(String[] args) throws Exception {
        check("josephlouiscalata@gmail.com".equals(ReportEmail.DEVELOPER_EMAIL));
        check(ReportEmail.isSet(ReportEmail.DEVELOPER_EMAIL));
        check(ReportEmail.canSend(1, ReportEmail.DEVELOPER_EMAIL));
        check(!ReportEmail.canSend(0, ReportEmail.DEVELOPER_EMAIL));
        check(!ReportEmail.canSend(1, ""));
        check(!ReportEmail.isSet(""));
        check(!ReportEmail.isSet(null));
        check(ReportEmail.isSet("reports@example.com"));
        check(ReportEmail.isSet("first.last+gpu@mail.example.org"));
        check(!ReportEmail.isSet("example.com"));
        check(!ReportEmail.isSet("@example.com"));
        check(!ReportEmail.isSet("reports@"));
        check(!ReportEmail.isSet("reports@example"));
        check(!ReportEmail.isSet("reports@.example.com"));
        check(!ReportEmail.isSet("a@b@example.com"));
        check(!ReportEmail.isSet("reports @example.com"));
        check(!ReportEmail.isSet("reports@example.com?cc=x@example.com"));
        check(!ReportEmail.isSet("reports@example.com\n"));
        check(!ReportEmail.isSet("r\u00e9ports@example.com"));
        check(!ReportEmail.isSet("r".repeat(250) + "@example.com"));
        check("mailto:reports@example.com".equals(ReportEmail.mailto("reports@example.com")));
        try {
            ReportEmail.mailto("");
            throw new AssertionError("an unset address must not make a mailto URI");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        java.io.File attachment = java.io.File.createTempFile("report-email-", ".txt");
        try {
            String maximumAnswers = "é".repeat(AnswerReports.MAX_REPORTS
                    * AnswerReports.MAX_ANSWER_CHARS);
            ReportEmail.writeAttachment(attachment, maximumAnswers);
            check(maximumAnswers.equals(java.nio.file.Files.readString(attachment.toPath())));
        } finally {
            attachment.delete();
        }
        java.io.File directory = java.nio.file.Files.createTempDirectory("report-attachments-").toFile();
        try {
            java.io.File exported = new java.io.File(directory,
                    "report-" + java.util.UUID.randomUUID() + ".txt");
            ReportEmail.writeAttachment(exported, "saved answer");
            check(exported.isFile());
            ReportEmail.clearAttachments(directory);
            check(!exported.exists());
            ReportEmail.clearAttachments(directory);
            java.io.File nested = new java.io.File(directory, "cannot-delete");
            check(nested.mkdir());
            try {
                ReportEmail.writeAttachment(nested, "saved answer");
                throw new AssertionError("attachment write failure must be reported");
            } catch (java.io.IOException expected) {
                check(nested.isDirectory());
            }
            try {
                ReportEmail.clearAttachments(directory);
                throw new AssertionError("cleanup failure must be reported");
            } catch (java.io.IOException expected) {
                check(nested.exists());
            }
            check(nested.delete());
        } finally {
            directory.delete();
        }
        System.out.println("ReportEmailTest OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
