package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class CompactComposerValidationWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String send = source.substring(source.indexOf("private boolean sendQuestion("),
                source.indexOf("/** Cover Retry sizing"));
        if (!source.contains("send.setOnClickListener(view -> askModels(true))")
                || !send.contains("R.string.enter_question")
                || !send.contains("text.getBytes(StandardCharsets.UTF_8).length > 4096")
                || !send.contains("R.string.question_too_long")
                || !send.contains("compactValidationError = validationError;\n                applyErrorView();")) {
            throw new AssertionError("Compact Send must display both draft validation errors");
        }
        if (!source.contains("setIfChanged(error, getString(compactValidationError));")
                || !source.contains("afterTextChanged(Editable text) {\n                clearCompactValidationError();")
                || !send.contains("if (sent) clearCompactValidationError();")) {
            throw new AssertionError("Keep the validation error through refreshes until editing or Send");
        }
        System.out.println("CompactComposerValidationWiringTest: OK");
    }
}
