package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class CompactComposerValidationWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", "");
        String send = source.substring(source.indexOf("privatebooleansendQuestion("),
                source.indexOf("/**CoverRetrysizing"));
        String sync = source.substring(source.indexOf("privatevoidsyncErrorVisibility()"),
                source.indexOf("privatevoidsetMainStatus("));
        if (!source.contains("send.setOnClickListener(view->askModels(true))")
                || !send.contains("text.isEmpty()?R.string.enter_question")
                || !send.contains("text.getBytes(StandardCharsets.UTF_8).length>4096?R.string.question_too_long")
                || !send.contains("if(validationError!=0){if(compact){compactValidationError=validationError;"
                        + "applyErrorView();}else{error.setText(validationError);}")) {
            throw new AssertionError("Compact Send must route validation through error visibility");
        }
        if (!sync.contains("if(TextUtils.isEmpty(error.getText())){setIfChanged(error,validation);}"
                + "elseif(!validation.contentEquals(error.getText())){compactValidationError=0;}")
                || !source.contains("afterTextChanged(Editabletext){clearCompactValidationError();")
                || !send.contains("if(sent)clearCompactValidationError();")) {
            throw new AssertionError("Keep validation until an operational error, edit, or successful Send");
        }
        System.out.println("CompactComposerValidationWiringTest: OK");
    }
}
