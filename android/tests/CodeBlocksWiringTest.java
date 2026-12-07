package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class CodeBlocksWiringTest {
    public static void main(String[] args) throws Exception {
        Path sources = Path.of("app/src/main/java/os/opos/launcher");
        String activity = read(sources, "MainActivity.java");
        String update = between(activity, "expandedBlocks.update(", ");");
        if (!update.stripTrailing().endsWith(", !coverMode")) {
            throw new AssertionError("expandedBlocks.update must end with !coverMode");
        }
        String factory = between(activity, "new AnswerBlocksView(this, () -> {", "return text;");
        require(factory, "text.setTextIsSelectable(true); text.setRevealOnFocusHint(false);");
        require(activity, "(view, raw, provisional, answerStart) -> "
                + "setMarkdownText(view, raw, true, provisional, answerStart)");
        require(activity, "AnswerMarkdown.render(raw, view.getPaint(), typography, answer, provisional, answerStart)");

        String view = read(sources, "AnswerBlocksView.java");
        require(view, "renderer.render(entry.text, part.raw, part.provisional, i == 0)");
        require(view, "AnswerBlocksPlan.keep(shownCode, parts)");
        require(view, "entry.copy.update(part, copyEnabled)");

        String copy = read(sources, "CodeCopyControl.java");
        require(copy, "String text = state.copyText(); if (text != null) copy(text);");
        require(copy, "clipboard.setPrimaryClip(ClipData.newPlainText( "
                + "context.getString(R.string.code_clip_label), text));");
        System.out.println("CodeBlocksWiringTest: OK");
    }

    private static String read(Path sources, String file) throws Exception {
        return Files.readString(sources.resolve(file)).replaceAll("\\s+", " ");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("Missing " + start);
        int to = source.indexOf(end, from + start.length());
        if (to < 0) throw new AssertionError("Missing end after " + start);
        return source.substring(from + start.length(), to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }
}
