package os.opos.launcher;

import android.content.Context;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class AnswerBlocksView {
    interface Renderer {
        boolean render(TextView view, String raw, boolean provisional, boolean answerStart);
    }

    private static final class Entry {
        final TextView text;
        final CodeCopyControl copy;
        CodeBlocks.Part part;

        Entry(TextView text, CodeCopyControl copy) {
            this.text = text;
            this.copy = copy;
        }
    }

    private final LinearLayout column;
    private final Supplier<TextView> texts;
    private final Supplier<Button> buttons;
    private final Renderer renderer;
    private final CodeCopyControl.Failure failure;
    private final int gapPx;
    private final List<Entry> entries = new ArrayList<>();
    private boolean updated;
    private String lastRaw;
    private boolean lastArriving, lastProvisional, lastCopyEnabled;

    AnswerBlocksView(Context context, Supplier<TextView> texts, Supplier<Button> buttons,
                     Renderer renderer, CodeCopyControl.Failure failure, int gapPx) {
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        this.texts = texts;
        this.buttons = buttons;
        this.renderer = renderer;
        this.failure = failure;
        this.gapPx = gapPx;
    }

    View view() {
        return column;
    }

    boolean update(String raw, boolean arriving, boolean provisional, boolean copyEnabled) {
        if (updated && Objects.equals(lastRaw, raw) && lastArriving == arriving
                && lastProvisional == provisional && lastCopyEnabled == copyEnabled) return false;
        updated = true;
        lastRaw = raw;
        lastArriving = arriving;
        lastProvisional = provisional;
        lastCopyEnabled = copyEnabled;

        List<CodeBlocks.Part> parts = CodeBlocks.parts(raw, arriving, provisional, copyEnabled);
        boolean[] shownCode = new boolean[entries.size()];
        for (int i = 0; i < entries.size(); i++) shownCode[i] = entries.get(i).copy != null;
        int keep = AnswerBlocksPlan.keep(shownCode, parts);
        boolean changed = keep != entries.size() || keep != parts.size();
        for (int i = entries.size() - 1; i >= keep; i--) {
            Entry entry = entries.remove(i);
            if (entry.copy != null) {
                entry.copy.release();
                column.removeView(entry.copy.view());
            }
            column.removeView(entry.text);
        }
        for (int i = keep; i < parts.size(); i++) {
            entries.add(addEntry(parts.get(i).code, i == 0 ? 0 : gapPx));
        }
        for (int i = 0; i < parts.size(); i++) {
            CodeBlocks.Part part = parts.get(i);
            Entry entry = entries.get(i);
            entry.part = part;
            changed |= renderer.render(entry.text, part.raw, part.provisional, i == 0);
            if (entry.copy != null) {
                entry.copy.update(part, copyEnabled);
            }
        }
        return changed;
    }

    private Entry addEntry(boolean code, int topMargin) {
        CodeCopyControl copy = null;
        if (code) {
            copy = new CodeCopyControl(buttons.get(), failure);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.gravity = Gravity.END;
            params.topMargin = topMargin;
            column.addView(copy.view(), params);
        }
        TextView text = texts.get();
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (!code) params.topMargin = topMargin;
        column.addView(text, params);
        return new Entry(text, copy);
    }

    ExpandedReaderPosition.Anchor anchorAt(int scrollY) {
        if (scrollY == 0) return null;
        int target = -1;
        for (int i = 0; i < entries.size(); i++) {
            TextView text = entries.get(i).text;
            Layout layout = text.getLayout();
            if (layout == null || layout.getLineCount() == 0) continue;
            target = i;
            if (scrollY < textTop(text) + layout.getLineTop(layout.getLineCount())) break;
        }
        if (target < 0) return null;
        Entry entry = entries.get(target);
        Layout layout = entry.text.getLayout();
        int top = textTop(entry.text);
        int line = layout.getLineForVertical(scrollY - top);
        int offset = layout.getLineStart(line);
        int sourceOffset = sourceOffsets(entry, target == 0)[offset] + entry.part.sourceStart;
        return new ExpandedReaderPosition.Anchor(sourceOffset, top + layout.getLineTop(line) - scrollY);
    }

    int scrollYForAnchor(ExpandedReaderPosition.Anchor anchor) {
        if (anchor == null) return 0;
        int target = -1;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            Layout layout = entry.text.getLayout();
            if (layout == null || layout.getLineCount() == 0) continue;
            target = i;
            if (anchor.sourceOffset() <= entry.part.sourceStart + entry.part.raw.length()) break;
        }
        if (target < 0) return 0;
        Entry entry = entries.get(target);
        Layout layout = entry.text.getLayout();
        int[] offsets = sourceOffsets(entry, target == 0);
        int wanted = anchor.sourceOffset() - entry.part.sourceStart;
        int low = 0;
        int high = offsets.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (offsets[mid] < wanted) low = mid + 1; else high = mid;
        }
        int top = textTop(entry.text) + layout.getLineTop(layout.getLineForOffset(low));
        return top - anchor.viewportOffset();
    }

    private static int[] sourceOffsets(Entry entry, boolean answerStart) {
        return AnswerMarkdownParser.sourceOffsets(entry.part.raw, entry.part.provisional, answerStart);
    }

    private static int textTop(TextView text) {
        return text.getTop() + text.getTotalPaddingTop();
    }

    int[] lineTops() {
        int children = column.getChildCount();
        int[] offsets = new int[children];
        int[][] tops = new int[children][];
        int count = 0;
        for (int i = 0; i < children; i++) {
            View child = column.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            offsets[count] = child.getTop();
            Layout layout = child instanceof Button ? null : ((TextView) child).getLayout();
            int[] lines = layout == null ? new int[]{0} : new int[layout.getLineCount()];
            if (layout != null) {
                for (int j = 0; j < lines.length; j++) lines[j] = layout.getLineTop(j);
            }
            tops[count++] = lines;
        }
        return AnswerBlocksPlan.mergeTops(Arrays.copyOf(offsets, count), Arrays.copyOf(tops, count));
    }

    void applyTextStyle(Consumer<TextView> style) {
        for (int i = 0; i < column.getChildCount(); i++) {
            style.accept((TextView) column.getChildAt(i));
        }
    }

    void release() {
        for (Entry entry : entries) {
            if (entry.copy != null) entry.copy.release();
        }
    }
}
