package os.opos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

public final class LayoutPreferenceTest {
    public static void main(String[] args) {
        MemoryPreferences store = new MemoryPreferences();
        LayoutPreference preference = new LayoutPreference(store);
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        preference.set(LayoutChoice.BUS);
        eq(LayoutChoice.BUS, preference.get());
        preference.set(LayoutChoice.FRONT_PAGE);
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        store.values.put(LayoutPreference.KEY, "unknown");
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        switchKeepsLaneState(false);
        switchKeepsLaneState(true);
        System.out.println("LayoutPreferenceTest: OK");
    }

    private static void switchKeepsLaneState(boolean cover) {
        Context context = new Context();
        LayoutPreference preference = new LayoutPreference(new MemoryPreferences());
        List<BusSpineModel.Stop> tapped = new ArrayList<>();
        BusSpineLayout bus = new BusSpineLayout(context, cover, tapped::add);
        View frontPage = new View(context);
        TextView composer = new TextView(context);
        composer.setText("Unsent draft");
        LinearLayout page = new LinearLayout(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        page.addView(frontPage, params);
        page.addView(bus, params);
        page.addView(composer, params);
        DisplayLayoutSlot slot = new DisplayLayoutSlot(preference, frontPage, bus);
        LinearLayout choices = InfoDisplayLayoutRow.build(context, preference.get(),
                0xffffffff, 0xff000000, 0xff777777, 16, slot::select);
        InfoDisplayLayoutRow.RadioRow frontChoice = (InfoDisplayLayoutRow.RadioRow) choices.getChildAt(0);
        InfoDisplayLayoutRow.RadioRow busChoice = (InfoDisplayLayoutRow.RadioRow) choices.getChildAt(1);
        InfoDisplayLayoutRow.RadioRow mixedChoice = (InfoDisplayLayoutRow.RadioRow) choices.getChildAt(2);
        eq(context.getString(R.string.layout_mixed) + ". "
                + context.getString(R.string.layout_mixed_description),
                mixedChoice.getContentDescription());
        eq(true, mixedChoice.performClick());
        eq(LayoutChoice.MIXED, preference.get());
        eq(true, mixedChoice.isChecked());
        eq(false, mixedChoice.isSelected());
        eq(true, slot.showsBus());
        eq(View.GONE, frontPage.getVisibility());
        eq(View.VISIBLE, bus.getVisibility());
        slot.setVisible(false);
        eq(false, slot.showsBus());
        eq(View.GONE, bus.getVisibility());
        slot.setVisible(true);
        eq(true, frontChoice.performClick());

        eq(View.VISIBLE, frontPage.getVisibility());
        eq(View.GONE, bus.getVisibility());
        eq(true, frontChoice.isChecked());
        eq(false, frontChoice.isSelected());
        eq(true, busChoice.performClick());
        eq(LayoutChoice.BUS, preference.get());
        eq(true, busChoice.isChecked());
        eq(false, busChoice.isSelected());
        eq(false, frontChoice.isChecked());
        eq(false, mixedChoice.isChecked());
        eq(View.GONE, frontPage.getVisibility());
        eq(View.VISIBLE, bus.getVisibility());

        NewspaperSummary.Lane macLane = lane("gpu", "Mac model", "Paused", "First answer");
        NewspaperSummary.Lane phoneLane = lane("phone", "Phone model", "Done", "Phone answer");
        BusSpineModel.Stop mac = BusSpineModel.fromLane(BusSpineModel.Kind.MAC_MODEL, macLane);
        List<BusSpineModel.Stop> phones = BusSpineModel.phoneStops(
                Collections.singletonList(phoneLane), cover);
        List<BusSpineModel.Stop> stops = cover
                ? BusSpineModel.cover(mac, phones, false, "", false, 144, 1.5f)
                : BusSpineModel.full(mac, "Phone · Fold", phones, false, "", false, false);
        bus.setStops(stops, 0xffffffff, 0xff000000, 0xff008000, 0xffaa0000, 1.5f, 16, 12);
        TextView macRow = (TextView) bus.getChildAt(0);
        TextView phoneRow = (TextView) bus.getChildAt(stops.size() - 1);
        FrameStatePolicy.Frame pausedFrame = FrameStatePolicy.resolve(
                FrameStatePolicy.State.PAUSED, false, false, 900, 0f);
        eq(FrameStatePolicy.Style.DASHED, pausedFrame.style);
        eq("‖", pausedFrame.mark);
        eq(255, pausedFrame.alpha);
        FrameStatePolicy.Frame answeringFrame = FrameStatePolicy.resolve(
                FrameStatePolicy.State.ANSWERING, false, false, 900, 0f);
        eq(FrameStatePolicy.Style.ACTIVE, answeringFrame.style);
        eq(true, answeringFrame.animated);
        bus.updateFrame(0, pausedFrame, false);
        bus.updateFrame(stops.size() - 1, FrameStatePolicy.resolve(
                phones.get(0).frameState, false, false, 900, 0f), true);

        eq(true, frontChoice.performClick());
        eq(View.VISIBLE, frontPage.getVisibility());
        eq(View.GONE, bus.getVisibility());
        eq(true, busChoice.performClick());
        DisplayLayoutSlot coverSlot = new DisplayLayoutSlot(preference, frontPage, bus);
        eq(true, coverSlot.showsBus());
        coverSlot.setVisible(false);
        eq(false, coverSlot.showsBus());
        eq(View.GONE, bus.getVisibility());
        eq(View.GONE, frontPage.getVisibility());
        coverSlot.setVisible(true);
        eq(true, coverSlot.showsBus());
        eq(View.VISIBLE, bus.getVisibility());
        eq(macRow, bus.getChildAt(0));
        eq(composer, page.getChildAt(2));
        eq("Unsent draft", composer.getText());
        eq(true, macRow.performClick());
        eq(true, phoneRow.performClick());
        eq("First answer", tapped.get(0).fullAnswer);
        eq("gpu", tapped.get(0).pane);
        eq("Phone answer", tapped.get(1).fullAnswer);
        eq(FrameStatePolicy.State.DONE, tapped.get(1).frameState);
        eq("‖", drawnMark(macRow));
        eq("✓", drawnMark(phoneRow));

        UiSettings readerSettings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();
            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }
            @Override public void put(String key, String value) { values.put(key, value); }
        });
        readerSettings.setReaderMode(true);
        Typography typography = new Typography(context);
        typography.useReader(readerSettings);
        bus.useTypography(typography);
        String answer = "A visible excerpt " + "long text ".repeat(30);
        BusSpineModel.Stop longAnswer = BusSpineModel.fromLane(BusSpineModel.Kind.PHONE_MODEL,
                lane("phone", "A wide model name with metrics", "Done", answer));
        bus.setStops(List.of(longAnswer), 0xffffffff, 0xff000000, 0xff008000, 0xffaa0000, 1.5f, 16, 12);
        TextView excerpt = (TextView) bus.getChildAt(0);
        int height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        excerpt.measure(View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY), height);
        if (cover) {
            eq(2, excerpt.getMaxLines());
        } else {
            eq(true, excerpt.getMaxLines() > 3);
            excerpt.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY), height);
            eq(3, excerpt.getMaxLines());
            String visible = excerpt.getText().toString();
            eq(true, visible.contains("\nA visible excerpt"));
            eq(true, visible.endsWith("…"));
            eq(false, visible.contains(answer));
        }

        bus.setMixed(true, !cover);
        bus.setStops(BusSpineModel.mixed(mac, phones), 0xffffffff, 0xff000000,
                0xff008000, 0xffaa0000, 1.5f, 16, 12);
        LinearLayout computers = (LinearLayout) bus.getChildAt(0);
        LinearLayout phoneGroup = (LinearLayout) bus.getChildAt(1);
        eq(2, computers.getChildCount());
        eq(2, phoneGroup.getChildCount());
        bus.setStops(List.of(mac, mac, phones.get(0)), 0xffffffff, 0xff000000,
                0xff008000, 0xffaa0000, 1.5f, 16, 12);
        eq(3, computers.getChildCount());
        eq(2, phoneGroup.getChildCount());
        eq(true, phoneGroup.getChildAt(1).performClick());
        eq("Phone answer", tapped.get(2).fullAnswer);

    }

    private static NewspaperSummary.Lane lane(String pane, String label, String state, String answer) {
        return new NewspaperSummary.Lane(label, answer, state, null, null, true,
                2, false, null, false, pane);
    }

    private static String drawnMark(TextView row) {
        Canvas canvas = new Canvas();
        FrameStateDrawable frame = (FrameStateDrawable) row.getBackground();
        frame.setBounds(0, 0, 200, 48);
        frame.draw(canvas);
        return canvas.text;
    }

    private static final class MemoryPreferences implements SharedPreferences {
        final Map<String, String> values = new HashMap<>();

        public String getString(String key, String fallback) {
            return values.containsKey(key) ? values.get(key) : fallback;
        }

        public Editor edit() {
            return new Editor() {
                private String key;
                private String value;

                public Editor putString(String nextKey, String nextValue) {
                    key = nextKey; value = nextValue; return this;
                }

                public void apply() { values.put(key, value); }
            };
        }
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
