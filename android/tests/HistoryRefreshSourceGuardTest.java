package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Source guard for the saved-question send path in MainActivity. */
public final class HistoryRefreshSourceGuardTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", "");
        String refresh = source.substring(source.indexOf("privatevoidrefreshHistoryIssue("),
                source.indexOf("privatevoidaddThenVersusNow("));
        int clearValidation = refresh.indexOf("clearCompactValidationError();");
        int send = refresh.indexOf("if(sendQuestion(payload,false,false,HistoryRefresh.followUp(replay))){");
        int fallback = refresh.indexOf("if(error.getText()==null||error.getText().length()==0){"
                + "error.setText(R.string.history_refresh_not_sent);}");
        if (clearValidation < 0 || send <= clearValidation || fallback <= send) {
            throw new AssertionError("Clear draft validation before sending a saved question, "
                    + "then use the History fallback when the send supplies no error");
        }
        System.out.println("HistoryRefreshSourceGuardTest: OK");
    }
}
