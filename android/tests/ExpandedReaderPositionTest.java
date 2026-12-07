package os.opos.launcher;

import android.content.Context;
import android.text.Layout;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

public final class ExpandedReaderPositionTest {
    public static void main(String[] args) {
        ExpandedReaderPosition.Anchor anchor = new ExpandedReaderPosition.Anchor(230, -4);
        ExpandedReaderPosition saved = new ExpandedReaderPosition("g1", "old", anchor, true, false, true);
        check(saved.matches("old") && !saved.matches("replacement") && !saved.matches(null));
        check(!saved.followsStream(true) && !saved.followsStream(false));
        ExpandedReaderPosition following = new ExpandedReaderPosition("phone", "live", anchor, false, true, false);
        check(following.followsStream(true) && !following.followsStream(false));
        check(!new ExpandedReaderPosition("unknown", "old", anchor, true, false, false).matches("old"));
        checkPostureChanges();
        checkMarkdownOffsets();
    }

    private static void checkPostureChanges() {
        String raw = " \r\n# Intro **word** here\r\n\r\n```java\r\n  first();\r\n  second();\r\n```"
                + "\r\n\r\nEnd prose with **word** here";
        AnswerBlocksView cover = reader(raw, false);
        LaidOutText coverText = text(cover, 0);
        String rendered = coverText.getText().toString();
        coverText.place(0, 15, 0, rendered.indexOf("  first"), rendered.indexOf("  second"),
                rendered.indexOf("End"), rendered.lastIndexOf("word"));

        AnswerBlocksView inner = reader(raw, true);
        text(inner, 0).place(0, 20, 0);
        LaidOutText code = text(inner, 2);
        code.place(95, 22, 0, code.getText().toString().indexOf("  second"));
        text(inner, 3).place(150, 20, 0);

        ExpandedReaderPosition.Anchor unfolding = cover.anchorAt(35);
        check(unfolding.sourceOffset() == raw.indexOf("  second") && unfolding.viewportOffset() == -3);
        check(inner.scrollYForAnchor(unfolding) == 122);
        ExpandedReaderPosition.Anchor folding = inner.anchorAt(156);
        check(folding.sourceOffset() == raw.indexOf("End") && folding.viewportOffset() == -4);
        check(cover.scrollYForAnchor(folding) == 51);
        check(inner.scrollYForAnchor(cover.anchorAt(65)) == 155);
        check(cover.scrollYForAnchor(inner.anchorAt(80)) == 0);
        check(inner.scrollYForAnchor(cover.anchorAt(0)) == 0);
    }

    private static void checkMarkdownOffsets() {
        String raw = "\n> A \\* and **bold**\n- **unclosed\n| first | second |\n| --- | --- |\n| a | b |";
        String rendered = AnswerMarkdownParser.parse(raw, true, false).text;
        int[] offsets = AnswerMarkdownParser.sourceOffsets(raw, false, true);
        check(offsets.length == rendered.length() + 1);
        for (String word : new String[]{"A", "*", "bold", "unclosed", "first", "second", "b"}) {
            int at = word.equals("b") ? rendered.lastIndexOf(word) : rendered.indexOf(word);
            int expected = word.equals("b") ? raw.lastIndexOf(word) : raw.indexOf(word);
            check(offsets[at] == expected);
        }
    }

    private static AnswerBlocksView reader(String raw, boolean split) {
        Context context = new Context();
        AnswerBlocksView blocks = new AnswerBlocksView(context, () -> new LaidOutText(context),
                () -> new Button(context), (view, markdown, provisional, start) -> {
                    view.setText(AnswerMarkdownParser.parse(markdown, true, provisional, start).text);
                    return true;
                }, message -> { throw new AssertionError(message); }, 8);
        blocks.update(raw, false, false, split);
        return blocks;
    }

    private static LaidOutText text(AnswerBlocksView reader, int child) {
        return (LaidOutText) ((ViewGroup) reader.view()).getChildAt(child);
    }

    private static final class LaidOutText extends TextView {
        private Layout layout;

        LaidOutText(Context context) { super(context); }

        void place(int top, int lineHeight, int... lineStarts) {
            layout = new Layout(lineHeight, lineStarts);
            setPadding(0, 2, 0, 0);
            layout(0, top, 100, top + 2 + layout.getLineTop(layout.getLineCount()));
        }

        @Override public Layout getLayout() { return layout; }
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
