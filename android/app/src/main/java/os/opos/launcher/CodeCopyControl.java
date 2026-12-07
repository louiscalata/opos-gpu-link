package os.opos.launcher;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;

final class CodeCopyControl {
    interface Failure {
        void show(String message);
    }

    static final int COPIED_MS = 2000;

    private final Button button;
    private final Failure failure;
    private final CodeCopyState state = new CodeCopyState();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable revert = this::revert;

    CodeCopyControl(Button button, Failure failure) {
        this.button = button;
        this.failure = failure;
        button.setOnClickListener(ignored -> {
            String text = state.copyText();
            if (text != null) copy(text);
        });
        button.setVisibility(View.GONE);
    }

    View view() {
        return button;
    }

    void update(CodeBlocks.Part part, boolean enabled) {
        if (!state.update(CodeCopyState.showFor(part, enabled), part.text, part.position, part.count)) return;
        if (!state.copied()) {
            handler.removeCallbacks(revert);
            button.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        }
        render();
    }

    private void render() {
        button.setVisibility(switch (state.show()) {
            case OFFER -> View.VISIBLE;
            case RESERVE -> View.INVISIBLE;
            case HIDE -> View.GONE;
        });
        Context context = button.getContext();
        button.setText(state.label().kind == CodeCopyState.Kind.COPIED ? R.string.code_copied : R.string.code_copy);
        CodeCopyState.Text description = state.description();
        button.setContentDescription(switch (description.kind) {
            case DESCRIBE_ONE -> context.getString(R.string.code_copy_one_description, description.args);
            case DESCRIBE_NTH -> context.getString(R.string.code_copy_nth_description, description.args);
            default -> null;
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
    }
}
