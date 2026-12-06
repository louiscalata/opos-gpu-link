package os.opos.launcher;

import android.text.TextUtils;
import android.text.StaticLayout;
import android.widget.Button;
import android.widget.TextView;
import android.view.View;

final class FlipLedgerViews {
    private FlipLedgerViews() {}

    static void coverBody(TextView body) {
        body.setMaxLines(FlipLedgerPolicy.COVER_BODY_LINES);
        body.setEllipsize(TextUtils.TruncateAt.END);
    }

    static String fitCoverBody(TextView body, String full, int widthPx) {
        int width = Math.max(1, widthPx - body.getPaddingLeft() - body.getPaddingRight());
        String candidate = full;
        boolean shortened = false;
        while (StaticLayout.Builder.obtain(candidate, 0, candidate.length(), body.getPaint(), width)
                .build().getLineCount() > body.getMaxLines()) {
            int boundary = Math.max(candidate.lastIndexOf(' '), candidate.lastIndexOf('\n'));
            if (boundary < 0) return "…";
            candidate = candidate.substring(0, boundary).trim();
            shortened = true;
        }
        if (!shortened) return candidate;
        while (StaticLayout.Builder.obtain(candidate + "…", 0, candidate.length() + 1,
                body.getPaint(), width).build().getLineCount() > body.getMaxLines()) {
            int boundary = Math.max(candidate.lastIndexOf(' '), candidate.lastIndexOf('\n'));
            if (boundary < 0) return "…";
            candidate = candidate.substring(0, boundary).trim();
        }
        return candidate + "…";
    }

    static void heading(TextView heading, boolean flipInner) {
        heading.setVisibility(flipInner ? View.VISIBLE : View.GONE);
        if (flipInner) heading.setAccessibilityHeading(true);
    }

    static void coverAction(Button action, int widthPx, int heightPx, int floorPx) {
        int width = Math.max(Math.max(widthPx, floorPx),
                Math.max(action.getMinWidth(), action.getMinimumWidth()));
        int height = Math.max(Math.max(heightPx, floorPx), action.getMinHeight());
        action.setMinHeight(height);
        action.setMinimumHeight(height);
        action.setMinWidth(width);
        action.setMinimumWidth(width);
    }
}
