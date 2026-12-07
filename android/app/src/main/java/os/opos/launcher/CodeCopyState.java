package os.opos.launcher;

import java.util.Arrays;
import java.util.Objects;

final class CodeCopyState {
    enum Show { HIDE, RESERVE, OFFER }
    enum Kind { COPY, COPIED, DESCRIBE_ONE, DESCRIBE_NTH, NONE }

    static final class Text {
        final Kind kind;
        final Object[] args;

        Text(Kind kind, Object... args) {
            this.kind = kind;
            this.args = args;
        }
    }

    static Show showFor(CodeBlocks.Part part, boolean enabled) {
        if (!part.code || !enabled) return Show.HIDE;
        return part.copyable ? Show.OFFER : Show.RESERVE;
    }

    private Show show = Show.HIDE;
    private String text;
    private int position, count;
    private boolean copied;

    boolean update(Show show, String text, int position, int count) {
        Show previousShow = this.show;
        Kind previousLabel = label().kind;
        Text previousDescription = description();
        String previousCopyText = copyText();

        if (!Objects.equals(this.text, text)) copied = false;
        this.show = show;
        this.text = text;
        this.position = position;
        this.count = count;

        Text description = description();
        return previousShow != show || previousLabel != label().kind
                || previousDescription.kind != description.kind
                || !Arrays.equals(previousDescription.args, description.args)
                || !Objects.equals(previousCopyText, copyText());
    }

    Show show() {
        return show;
    }

    Text label() {
        return new Text(copied ? Kind.COPIED : Kind.COPY);
    }

    Text description() {
        if (show != Show.OFFER || copied) return new Text(Kind.NONE);
        String preview = CodeBlocks.preview(text);
        return count == 1 ? new Text(Kind.DESCRIBE_ONE, preview)
                : new Text(Kind.DESCRIBE_NTH, position, count, preview);
    }

    String copyText() {
        return show == Show.OFFER ? text : null;
    }

    boolean copied() {
        return copied;
    }

    void afterCopy() {
        copied = true;
    }

    void afterRevert() {
        copied = false;
    }

    void afterFailure() {
        copied = false;
    }
}
