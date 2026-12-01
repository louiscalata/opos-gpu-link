package os.opos.launcher;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Vertical Bus spine. The caller owns its data and answer inspector. */
final class BusSpineLayout extends LinearLayout {
    interface StopListener { void onStopTapped(BusSpineModel.Stop stop); }

    private final List<TextView> rows = new ArrayList<>();
    private final List<FrameStateDrawable> frames = new ArrayList<>();
    private final StopListener listener;
    private final boolean cover;
    private java.util.function.Function<String, String> pausePrompt = pane -> "";
    private List<BusSpineModel.Stop> stops = Collections.emptyList();

    BusSpineLayout(Context context, boolean cover, StopListener listener) {
        super(context);
        this.cover = cover;
        this.listener = listener;
        setOrientation(VERTICAL);
    }

    void setPausePrompt(java.util.function.Function<String, String> prompt) { pausePrompt = prompt; }

    List<BusSpineModel.Stop> stops() { return stops; }

    void setStops(List<BusSpineModel.Stop> stops, int ink, int paper, int success,
                  int error, float fontScale, int bodySizeSp, int compactSizeSp) {
        this.stops = stops;
        setBackgroundColor(paper);
        while (rows.size() > stops.size()) {
            int last = rows.size() - 1;
            removeViewAt(last);
            rows.remove(last);
            frames.remove(last);
        }
        while (rows.size() < stops.size()) addRow();
        for (int i = 0; i < stops.size(); i++) {
            BusSpineModel.Stop stop = stops.get(i);
            TextView row = rows.get(i);
            FrameStateDrawable frame = frames.get(i);
            String text = cover ? stop.model : fullText(stop);
            String description = stop.contentDescription();
            boolean lanePaused = !stop.pane.isEmpty() && stop.frameState == FrameStatePolicy.State.PAUSED;
            if (lanePaused) {
                String prompt = pausePrompt.apply(stop.pane);
                text += "\n" + prompt;
                description += ", " + prompt;
            }
            row.setMaxLines(lanePaused ? Integer.MAX_VALUE : cover ? 1 : 3);
            if (!text.contentEquals(row.getText())) row.setText(text);
            if (!description.contentEquals(row.getContentDescription() == null
                    ? "" : row.getContentDescription())) row.setContentDescription(description);
            row.setTextColor(stop.frameState == FrameStatePolicy.State.DONE
                    ? FrameStateDrawable.WHITE : ink);
            int textSizeSp = cover ? compactSizeSp : bodySizeSp;
            row.setTextSize(textSizeSp);
            row.setMinHeight(dp(cover ? BusSpineModel.coverRowHeightDp(fontScale) : 64));
            boolean actionable = !stop.pane.isEmpty();
            row.setClickable(actionable);
            row.setFocusable(actionable);
            frame.setTextSize(textSizeSp * getResources().getDisplayMetrics().scaledDensity);
            frame.setPalette(success, error, 0xff5c5c5c, ink);
        }
    }

    private void addRow() {
        int index = rows.size();
        TextView row = new TextView(getContext());
        row.setMaxLines(cover ? 1 : 3);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(Space.S), dp(cover ? Space.XS : Space.S),
                dp(Space.L), dp(cover ? Space.XS : Space.S));
        row.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setOnClickListener(view -> {
            BusSpineModel.Stop stop = stops.get(index);
            if (!stop.pane.isEmpty()) listener.onStopTapped(stop);
        });
        FrameStateDrawable frame = new FrameStateDrawable(getResources().getDisplayMetrics().density);
        row.setBackground(frame);
        rows.add(row);
        frames.add(frame);
        addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    void updateFrame(int stopIndex, FrameStatePolicy.Frame frame, boolean retried) {
        frames.get(stopIndex).setFrame(frame);
        frames.get(stopIndex).setRetried(retried);
        TextView row = rows.get(stopIndex);
        int inset = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
        row.invalidate(inset, inset, row.getWidth() - inset, row.getHeight() - inset);
    }

    void updateFrameAlpha(int stopIndex, int alpha) {
        frames.get(stopIndex).setAnimatedAlpha(alpha);
        TextView row = rows.get(stopIndex);
        int inset = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
        row.invalidate(inset, inset, row.getWidth() - inset, row.getHeight() - inset);
    }

    private static String fullText(BusSpineModel.Stop stop) {
        if (stop.kind == BusSpineModel.Kind.CABLE || stop.kind == BusSpineModel.Kind.PHONE_LABEL
                || stop.kind == BusSpineModel.Kind.MORE) return stop.model;
        String first = stop.model + "   " + stop.time + "   " + stop.words + " words";
        return stop.excerpt.isEmpty() ? first : first + "\n" + stop.excerpt;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
