package os.opos.launcher;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;

import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;

final class CodeCopyControl {
    interface Chooser {
        Dialog choose(String[] rows, IntConsumer picked);
    }

    interface Failure {
        void show(String message);
    }

    static final int COPIED_MS = 2000;

    private final Button button;
    private final Chooser chooser;
    private final Failure failure;
    private final CodeCopyState state = new CodeCopyState();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable revert = this::revert;

    private Dialog shown;
    private String lastRaw;
    private Boolean lastArriving;
    private Boolean lastProvisional;

    CodeCopyControl(Button button, Chooser chooser, Failure failure) {
        this.button = button;
        this.chooser = chooser;
        this.failure = failure;
        button.setOnClickListener(ignored -> tap());
        button.setVisibility(View.GONE);
    }

    View view() {
        return button;
    }

    void update(String raw, boolean arriving, boolean provisional) {
        if (Objects.equals(lastRaw, raw) && Objects.equals(lastArriving, arriving)
                && Objects.equals(lastProvisional, provisional)) return;
        lastRaw = raw;
        lastArriving = arriving;
        lastProvisional = provisional;
        if (!state.onBlocksChanged(CodeBlocks.read(raw, arriving, provisional))) return;
        dismissChooser();
        if (!state.copied()) {
            handler.removeCallbacks(revert);
            button.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        }
        render();
    }

    private void render() {
        CodeBlocks.Result blocks = state.blocks();
        button.setVisibility(blocks.visible() ? View.VISIBLE : View.GONE);
        Context context = button.getContext();
        CodeCopyState.Text label = CodeCopyState.label(blocks, state.copied());
        switch (label.kind) {
            case COPY -> button.setText(context.getString(R.string.code_copy));
            case COPY_MANY -> button.setText(context.getString(R.string.code_copy_many, label.arg));
            case COPIED -> button.setText(context.getString(R.string.code_copied));
            default -> { }
        }
        CodeCopyState.Text description = CodeCopyState.description(blocks, state.copied());
        button.setContentDescription(switch (description.kind) {
            case DESCRIBE_ONE -> context.getString(R.string.code_copy_one_description, description.arg);
            case DESCRIBE_MANY -> context.getString(R.string.code_copy_many_description, description.arg);
            default -> null;
        });
    }

    private void tap() {
        switch (state.tap(shown != null && shown.isShowing())) {
            case COPY -> copy(state.copyText());
            case CHOOSE -> choose();
            case IGNORE -> { }
        }
    }

    private void choose() {
        Context context = button.getContext();
        List<String> blocks = state.blocks().blocks;
        String[] rows = new String[blocks.size()];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = context.getString(R.string.code_copy_row, i + 1, CodeBlocks.preview(blocks.get(i)));
        }
        shown = chooser.choose(rows, which -> {
            shown = null;
            String text = state.pick(which);
            if (text != null) copy(text);
        });
    }

    private void copy(String text) {
        Context context = button.getContext();
        try {
            ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
            if (clipboard == null) throw new IllegalStateException();
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    context.getString(R.string.code_clip_label), text));
        } catch (RuntimeException exception) {
            handler.removeCallbacks(revert);
            state.afterFailure();
            button.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
            render();
            failure.show(context.getString(R.string.code_copy_failed));
            return;
        }
        button.setContentDescription(null);
        button.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        state.afterCopy();
        render();
        AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
        int timeout = accessibility == null ? COPIED_MS : accessibility.getRecommendedTimeoutMillis(
                COPIED_MS, AccessibilityManager.FLAG_CONTENT_TEXT);
        handler.removeCallbacks(revert);
        handler.postDelayed(revert, timeout);
    }

    private void revert() {
        state.afterRevert();
        button.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        render();
    }

    void release() {
        handler.removeCallbacks(revert);
        dismissChooser();
    }

    private void dismissChooser() {
        if (shown != null && shown.isShowing()) shown.dismiss();
        shown = null;
    }
}
