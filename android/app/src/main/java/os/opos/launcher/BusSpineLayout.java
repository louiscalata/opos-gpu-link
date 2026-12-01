package os.opos.launcher;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Self-contained vertical Bus spine. The caller owns its data and answer-inspector action. */
final class BusSpineLayout extends LinearLayout {
    interface StopListener { void onStopTapped(BusSpineModel.Stop stop); }

    private final List<BusSpineModel.Stop> stops;
    private final List<FrameStateDrawable> frames = new ArrayList<>();
    private final List<View> frameViews = new ArrayList<>();
    private final List<Integer> framedStops = new ArrayList<>();

    BusSpineLayout(Context context, List<BusSpineModel.Stop> stops, StopListener listener,
                   int ink, int paper, boolean cover, boolean cablePaused,
                   boolean reducedMotion, float fontScale, int bodySizeSp, int compactSizeSp,
                   long activeElapsedMs,
                   float frozenMacPhaseDegrees) {
        super(context);
        this.stops = Collections.unmodifiableList(new ArrayList<>(stops));
        setOrientation(VERTICAL);
        setBackgroundColor(paper);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int stopIndex = 0; stopIndex < this.stops.size(); stopIndex++) {
            BusSpineModel.Stop stop = this.stops.get(stopIndex);
            TextView row = new TextView(context);
            row.setText(cover ? compactText(stop) : fullText(stop));
            row.setMaxLines(cover ? 1 : 3);
            row.setTextColor(stop.selected ? paper : ink);
            row.setTextSize(cover ? compactSizeSp : bodySizeSp);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(context, Space.S), dp(context, cover ? Space.XS : Space.S),
                    dp(context, Space.S), dp(context, cover ? Space.XS : Space.S));
            row.setMinHeight(dp(context, cover ? BusSpineModel.coverRowHeightDp(fontScale) : 64));
            row.setContentDescription(stop.contentDescription());
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (stop.selected) {
                row.setBackground(new ColorDrawable(ink));
            } else {
                FrameStateDrawable frame = new FrameStateDrawable();
                frame.setTextSize((cover ? compactSizeSp : bodySizeSp) * fontScale);
                boolean freezeMac = cablePaused && stop.kind == BusSpineModel.Kind.MAC_MODEL
                        && stop.frameState == FrameStatePolicy.State.ANSWERING;
                frame.setFrame(FrameStatePolicy.resolve(stop.frameState, reducedMotion,
                        freezeMac, activeElapsedMs, frozenMacPhaseDegrees));
                row.setBackground(frame);
                frames.add(frame);
                frameViews.add(row);
                framedStops.add(stopIndex);
            }
            if (listener != null && stop.kind != BusSpineModel.Kind.CABLE
                    && stop.kind != BusSpineModel.Kind.PHONE_LABEL) {
                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(view -> listener.onStopTapped(stop));
            }
            addView(row, new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
    }

    List<BusSpineModel.Stop> stops() { return stops; }

    void updateFrame(int stopIndex, FrameStatePolicy.Frame frame) {
        for (int i = 0; i < framedStops.size(); i++) {
            if (framedStops.get(i) == stopIndex) {
                frames.get(i).setFrame(frame);
                frameViews.get(i).invalidate();
                return;
            }
        }
    }

    private static String fullText(BusSpineModel.Stop stop) {
        if (stop.kind == BusSpineModel.Kind.CABLE || stop.kind == BusSpineModel.Kind.PHONE_LABEL
                || stop.kind == BusSpineModel.Kind.MORE) return stop.model;
        String first = stop.model + "   " + stop.time + "   " + stop.words + " words";
        return stop.excerpt.isEmpty() ? first : first + "\n" + twoLines(stop.excerpt);
    }

    private static String compactText(BusSpineModel.Stop stop) {
        return stop.model;
    }

    private static String twoLines(String excerpt) {
        String normalized = excerpt.replace('\n', ' ').trim();
        int split = normalized.lastIndexOf(' ', Math.min(48, normalized.length() - 1));
        if (split <= 0) split = Math.min(48, normalized.length());
        return normalized.substring(0, split).trim() + (split < normalized.length()
                ? "\n" + normalized.substring(split).trim() : "");
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
