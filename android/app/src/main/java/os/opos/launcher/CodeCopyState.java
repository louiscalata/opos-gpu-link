package os.opos.launcher;

final class CodeCopyState {
    enum Kind { HIDDEN, COPY, COPY_MANY, COPIED, DESCRIBE_ONE, DESCRIBE_MANY, NONE }
    enum Tap { IGNORE, COPY, CHOOSE }

    static final class Text {
        final Kind kind;
        final Object arg;

        Text(Kind kind, Object arg) {
            this.kind = kind;
            this.arg = arg;
        }
    }

    static Text label(CodeBlocks.Result result, boolean copied) {
        if (!result.visible()) return new Text(Kind.HIDDEN, null);
        if (copied) return new Text(Kind.COPIED, null);
        int count = result.blocks.size();
        return count > 1 ? new Text(Kind.COPY_MANY, count) : new Text(Kind.COPY, null);
    }

    static Text description(CodeBlocks.Result result, boolean copied) {
        if (!result.visible() || copied) return new Text(Kind.NONE, null);
        int count = result.blocks.size();
        return count > 1 ? new Text(Kind.DESCRIBE_MANY, count)
                : new Text(Kind.DESCRIBE_ONE, CodeBlocks.preview(result.blocks.get(0)));
    }

    private CodeBlocks.Result blocks = CodeBlocks.Result.NONE;
    private boolean copied;
    private CodeBlocks.Result offered;

    CodeBlocks.Result blocks() {
        return blocks;
    }

    boolean copied() {
        return copied;
    }

    boolean onBlocksChanged(CodeBlocks.Result next) {
        if (blocks.sameAs(next)) return false;
        if (blocks.blocks.size() != next.blocks.size()) copied = false;
        blocks = next;
        offered = null;
        return true;
    }

    Tap tap(boolean chooserShowing) {
        if (!blocks.visible() || chooserShowing) return Tap.IGNORE;
        if (!blocks.needsChooser()) return Tap.COPY;
        offered = blocks;
        return Tap.CHOOSE;
    }

    String copyText() {
        return blocks.blocks.get(0);
    }

    String pick(int index) {
        String selected = offered == blocks && index >= 0 && index < blocks.blocks.size()
                ? blocks.blocks.get(index) : null;
        offered = null;
        return selected;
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
