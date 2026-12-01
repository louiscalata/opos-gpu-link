package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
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
    private final LinearLayout macGroup;
    private final LinearLayout phoneGroup;
    private boolean mixed;
    private final Paint branch = new Paint(0);
    private List<BusSpineModel.Stop> stops = Collections.emptyList();

    BusSpineLayout(Context context, boolean cover, StopListener listener) {
        super(context);
        this.cover = cover;
        this.listener = listener;
        setOrientation(VERTICAL);
        macGroup = group(R.string.layout_mixed_computer);
        phoneGroup = group(R.string.layout_mixed_phone);
    }

    private LinearLayout group(int label) {
        LinearLayout group = new LinearLayout(getContext());
        group.setOrientation(VERTICAL);
        TextView heading = new TextView(getContext());
        heading.setText(getContext().getString(label));
        heading.setTypeface(getResources().getFont(R.font.noto_serif_bold));
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(Space.S), dp(Space.XS), dp(Space.S), dp(Space.XS));
        group.addView(heading);
        return group;
    }

    void setMixed(boolean value, boolean wide) {
        if (mixed != value) {
            removeAllViews();
            macGroup.removeViews(1, macGroup.getChildCount() - 1);
            phoneGroup.removeViews(1, phoneGroup.getChildCount() - 1);
            rows.clear();
            frames.clear();
            mixed = value;
            if (mixed) {
                addView(macGroup);
                addView(phoneGroup);
            }
        }
        int orientation = mixed && wide ? HORIZONTAL : VERTICAL;
        setOrientation(orientation);
        if (mixed) {
            for (LinearLayout group : new LinearLayout[]{macGroup, phoneGroup}) {
                boolean parallel = orientation == HORIZONTAL;
                group.setLayoutParams(new LayoutParams(
                        parallel ? 0 : LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT, parallel ? 1 : 0));
            }
        }
    }

    List<BusSpineModel.Stop> stops() { return stops; }

    void setStops(List<BusSpineModel.Stop> stops, int ink, int paper, int success,
                  int error, float fontScale, int bodySizeSp, int compactSizeSp) {
        this.stops = stops;
        setBackgroundColor(paper);
        branch.setColor(ink);
        for (LinearLayout group : new LinearLayout[]{macGroup, phoneGroup}) {
            TextView heading = (TextView) group.getChildAt(0);
            heading.setTextColor(ink);
            heading.setTextSize(compactSizeSp);
        }
        branch.setStrokeWidth(getResources().getDisplayMetrics().density);
        while (rows.size() > stops.size()) {
            int last = rows.size() - 1;
            TextView row = rows.get(last);
            ((LinearLayout) row.getParent()).removeView(row);
            rows.remove(last);
            frames.remove(last);
        }
        while (rows.size() < stops.size()) addRow();
        for (int i = 0; i < stops.size(); i++) {
            BusSpineModel.Stop stop = stops.get(i);
            TextView row = rows.get(i);
            FrameStateDrawable frame = frames.get(i);
            String text = cover ? stop.model : fullText(stop);
            if (!text.contentEquals(row.getText())) row.setText(text);
            String description = stop.contentDescription();
            if (!description.contentEquals(row.getContentDescription() == null
                    ? "" : row.getContentDescription())) row.setContentDescription(description);
            row.setTextColor(ink);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) row.getLayoutParams();
            int inset = !mixed && stop.kind == BusSpineModel.Kind.PHONE_MODEL ? dp(Space.M) : 0;
            if (params.leftMargin != inset) {
                params.leftMargin = inset;
                row.setLayoutParams(params);
            }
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

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (mixed) return;
        TextView first = null;
        TextView last = null;
        float x = getPaddingLeft() + branch.getStrokeWidth() / 2;
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).kind != BusSpineModel.Kind.PHONE_MODEL) continue;
            TextView row = rows.get(i);
            if (first == null) first = row;
            last = row;
            float center = row.getTop() + row.getHeight() / 2f;
            canvas.drawLine(x, center, row.getLeft(), center, branch);
        }
        if (first != null) {
            canvas.drawLine(x, first.getTop(), x, last.getTop() + last.getHeight() / 2f, branch);
        }
    }

    private void addRow() {
        int index = rows.size();
        TextView row = new TextView(getContext());
        row.setTypeface(getResources().getFont(R.font.noto_serif_regular));
        row.setMaxLines(cover ? 2 : 3);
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
        LinearLayout parent = !mixed ? this : stops.get(index).kind == BusSpineModel.Kind.MAC_MODEL
                ? macGroup : phoneGroup;
        parent.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    void updateFrame(int stopIndex, FrameStatePolicy.Frame frame) {
        frames.get(stopIndex).setFrame(frame);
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
