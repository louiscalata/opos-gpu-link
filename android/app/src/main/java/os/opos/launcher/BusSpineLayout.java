package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Vertical Bus spine. The caller owns its data and answer inspector. */
final class BusSpineLayout extends LinearLayout {
    interface StopListener { void onStopTapped(BusSpineModel.Stop stop); }

    private static final java.util.regex.Pattern PAIRING_CODE =
            java.util.regex.Pattern.compile("[0-9]{3} [0-9]{3}$");

    private final List<BusRow> rows = new ArrayList<>();
    private final List<FrameStateDrawable> frames = new ArrayList<>();
    private final StopListener listener;
    private final boolean cover;
    private Typography typography;
    private java.util.function.Function<String, String> pausePrompt = pane -> "";
    private final LinearLayout macGroup;
    private final LinearLayout phoneGroup;
    private boolean mixed;
    private int coverRowLimit = Integer.MAX_VALUE;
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
        heading.setTypeface(getResources().getFont(DesignTokens.active != null
                ? R.font.inter_semibold : R.font.noto_serif_bold));
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(Space.S), dp(Space.XS), dp(Space.S), dp(Space.XS));
        group.addView(heading);
        return group;
    }

    void setMixed(boolean value, boolean wide) {
        if (mixed != value) {
            clearRows();
            removeAllViews();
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
                int width = parallel ? 0 : LayoutParams.MATCH_PARENT;
                LayoutParams params = (LayoutParams) group.getLayoutParams();
                if (params == null || params.width != width) {
                    group.setLayoutParams(new LayoutParams(
                            width, LayoutParams.WRAP_CONTENT, parallel ? 1 : 0));
                }
            }
        }
    }

    void useTypography(Typography value) { typography = value; }

    void setPausePrompt(java.util.function.Function<String, String> prompt) { pausePrompt = prompt; }

    List<BusSpineModel.Stop> stops() { return stops; }

    void setStops(List<BusSpineModel.Stop> stops, int ink, int paper, int success,
                  int error, float fontScale, int bodySizeSp, int compactSizeSp) {
        for (int i = 0; i < Math.min(rows.size(), stops.size()); i++) {
            BusSpineModel.Stop stop = stops.get(i);
            if (!stop.pane.equals(this.stops.get(i).pane)
                    || rowParent(stop) != rows.get(i).getParent()) {
                clearRows();
                break;
            }
        }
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
            row.cancelPendingInputEvents();
            ((LinearLayout) row.getParent()).removeView(row);
            rows.remove(last);
            frames.remove(last);
        }
        while (rows.size() < stops.size()) addRow();
        for (int i = 0; i < stops.size(); i++) {
            BusSpineModel.Stop stop = stops.get(i);
            BusRow row = rows.get(i);
            FrameStateDrawable frame = frames.get(i);
            boolean reader = typography != null && typography.readerEnabled();
            String text = cover ? stop.model : fullText(stop, reader);
            if (stop.frameState == FrameStatePolicy.State.STALE) {
                text = stop.model + "\n" + stop.state
                        + (cover || stop.excerpt.isEmpty() ? "" : "\n" + stop.excerpt);
            }
            String description = stop.contentDescription();
            boolean lanePaused = !stop.pane.isEmpty() && stop.frameState == FrameStatePolicy.State.PAUSED;
            if (lanePaused) {
                String prompt = pausePrompt.apply(stop.pane);
                text += "\n" + prompt;
                description += ", " + prompt;
            }
            int headerEnd = reader && !cover && !lanePaused && !stop.excerpt.isEmpty()
                    ? text.indexOf('\n') : -1;
            row.setLineBudget(headerEnd, lanePaused ? Integer.MAX_VALUE : cover ? 2 : 3);
            if (!text.contentEquals(row.getText())
                    || reader != (row.getText() instanceof Spanned)) {
                CharSequence content = text;
                if (reader) {
                    if (stop.kind == BusSpineModel.Kind.CABLE) {
                        java.util.regex.Matcher code = PAIRING_CODE.matcher(stop.model);
                        content = typography.metricText(text, code.find() ? code.group() : "");
                    } else if (!cover && (stop.kind == BusSpineModel.Kind.MAC_MODEL
                            || stop.kind == BusSpineModel.Kind.PHONE_MODEL)) {
                        content = typography.metricText(text,
                                stop.time + "   " + stop.words + " words");
                    } else {
                        content = typography.metricText(text);
                    }
                }
                row.setText(content);
            }
            if (!description.contentEquals(row.getContentDescription() == null
                    ? "" : row.getContentDescription())) row.setContentDescription(description);
            row.setTextColor(stop.frameState == FrameStatePolicy.State.DONE
                    ? FrameStateDrawable.WHITE : ink);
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
            frame.setReaderMarks(reader);
            frame.setTextSize(textSizeSp * getResources().getDisplayMetrics().scaledDensity);
            frame.setPalette(success, error, 0xff5c5c5c, ink);
            int right = reader
                    ? Math.max(dp(Space.L), frame.markSpace()) : dp(Space.L);
            if (row.getPaddingRight() != right) {
                row.setPadding(row.getPaddingLeft(), row.getPaddingTop(), right, row.getPaddingBottom());
            }
        }
        applyCoverRowLimit();
    }

    void limitCoverRows(int limit) {
        if (!cover || DesignTokens.active == null) return;
        coverRowLimit = Math.max(0, limit);
        applyCoverRowLimit();
    }

    private void applyCoverRowLimit() {
        if (!cover || DesignTokens.active == null) return;
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).setVisibility(i < coverRowLimit ? VISIBLE : GONE);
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
        BusRow row = new BusRow(getContext());
        row.setTypeface(getResources().getFont(DesignTokens.active != null
                ? R.font.inter_regular : R.font.noto_serif_regular));
        row.setMaxLines(cover ? 2 : 3);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(Space.S), dp(cover ? Space.XS : Space.S),
                dp(Space.L), dp(cover ? Space.XS : Space.S));
        row.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setOnClickListener(view -> {
            if (index >= rows.size() || rows.get(index) != view) return;
            BusSpineModel.Stop stop = stops.get(index);
            if (!stop.pane.isEmpty()) listener.onStopTapped(stop);
        });
        FrameStateDrawable frame = new FrameStateDrawable(getResources().getDisplayMetrics().density);
        row.setBackground(frame);
        rows.add(row);
        frames.add(frame);
        rowParent(stops.get(index)).addView(row,
                new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout rowParent(BusSpineModel.Stop stop) {
        if (!mixed) return this;
        return stop.kind == BusSpineModel.Kind.MAC_MODEL ? macGroup : phoneGroup;
    }

    private void clearRows() {
        for (TextView row : rows) {
            row.cancelPendingInputEvents();
            ((LinearLayout) row.getParent()).removeView(row);
        }
        rows.clear();
        frames.clear();
    }

    void updateFrame(int stopIndex, FrameStatePolicy.Frame frame, boolean retried) {
        FrameStateDrawable drawable = frames.get(stopIndex);
        drawable.setFrame(frame);
        drawable.setRetried(retried);
        drawable.setShowQueuedEdge(ScoreboardLedger.State.QUEUED.word().equals(stops.get(stopIndex).state)
                && !stops.get(stopIndex).pane.isEmpty());
        rows.get(stopIndex).invalidate();
    }

    void updateFrameAlpha(int stopIndex, int alpha) {
        FrameStateDrawable frame = frames.get(stopIndex);
        if (!frame.isAnimated()) return;
        frame.setAnimatedAlpha(alpha);
        rows.get(stopIndex).invalidate();
    }

    private static final class BusRow extends TextView {
        private int headerEnd = -1;
        private int defaultLines = 3;

        BusRow(Context context) { super(context); }

        void setLineBudget(int headerEnd, int defaultLines) {
            if (this.headerEnd == headerEnd && this.defaultLines == defaultLines) return;
            this.headerEnd = headerEnd;
            this.defaultLines = defaultLines;
            setEllipsize(headerEnd < 0 ? null : TextUtils.TruncateAt.END);
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int lines = defaultLines;
            if (headerEnd >= 0) {
                int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                if (width > 0 && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
                    StaticLayout header = StaticLayout.Builder.obtain(getText(), 0, headerEnd,
                                    getPaint(), width)
                            .setBreakStrategy(getBreakStrategy())
                            .setHyphenationFrequency(getHyphenationFrequency())
                            .build();
                    lines = header.getLineCount() + 2;
                } else {
                    lines = Integer.MAX_VALUE;
                }
            }
            if (getMaxLines() != lines) setMaxLines(lines);
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static String fullText(BusSpineModel.Stop stop, boolean reader) {
        if (stop.kind == BusSpineModel.Kind.CABLE || stop.kind == BusSpineModel.Kind.PHONE_LABEL
                || stop.kind == BusSpineModel.Kind.MORE) return stop.model;
        String first = stop.model + "   " + stop.time + "   " + stop.words + " words";
        if (stop.excerpt.isEmpty()) return first;
        String excerpt = stop.excerpt;
        if (reader) {
            int end = Math.min(160, excerpt.length());
            if (end < excerpt.length() && Character.isLowSurrogate(excerpt.charAt(end))) end--;
            int lineEnd = excerpt.substring(0, end).indexOf('\n');
            if (lineEnd > 0) end = lineEnd;
            if (end < excerpt.length()) excerpt = excerpt.substring(0, end).trim() + "…";
        }
        return first + "\n" + excerpt;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
