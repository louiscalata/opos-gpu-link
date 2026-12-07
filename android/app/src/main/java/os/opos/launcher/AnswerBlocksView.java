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
import java.util.function.Supplier;

final class AnswerBlocksView {
    interface Renderer {
        boolean render(TextView view, String raw, boolean provisional, boolean answerStart);
    }

    private static final class Entry {
        final TextView text;
        final CodeCopyControl copy;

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

        List<CodeBlocks.Part> parts = CodeBlocks.parts(raw, arriving, provisional);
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
            changed |= renderer.render(entry.text, part.raw, part.provisional, i == 0);
            if (entry.copy != null) {
                entry.copy.update(part, copyEnabled);
                int textMargin = i == 0 || copyEnabled ? 0 : gapPx;
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) entry.text.getLayoutParams();
                if (params.topMargin != textMargin) {
                    params.topMargin = textMargin;
                    entry.text.setLayoutParams(params);
                }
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

    void release() {
        for (Entry entry : entries) {
            if (entry.copy != null) entry.copy.release();
        }
    }
}
