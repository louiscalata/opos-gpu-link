package os.opos.launcher;

final class ReportEmailTest {
    public static void main(String[] args) {
        check(ReportEmail.DEVELOPER_EMAIL.isEmpty() || ReportEmail.isSet(ReportEmail.DEVELOPER_EMAIL));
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
        System.out.println("ReportEmailTest OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
