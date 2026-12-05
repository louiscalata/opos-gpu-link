package os.opos.launcher;

final class ReportEmailTest {
    public static void main(String[] args) throws Exception {
        check("josephlouiscalata@gmail.com".equals(ReportEmail.DEVELOPER_EMAIL));
        check(ReportEmail.isSet(ReportEmail.DEVELOPER_EMAIL));
        check(ReportEmail.canSend(1, ReportEmail.DEVELOPER_EMAIL));
        check(!ReportEmail.canSend(0, ReportEmail.DEVELOPER_EMAIL));
        check(!ReportEmail.canSend(1, ""));
        check(ReportEmail.explanationHasEmail(ReportEmail.DEVELOPER_EMAIL));
        check(!ReportEmail.explanationHasEmail(""));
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
        System.out.println("ReportEmailTest OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
