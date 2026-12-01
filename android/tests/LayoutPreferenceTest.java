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
                0xffffffff, 0xff000000, 16, slot::select);
        View frontChoice = choices.getChildAt(0);
        View busChoice = choices.getChildAt(1);

        eq(View.VISIBLE, frontPage.getVisibility());
        eq(View.GONE, bus.getVisibility());
        eq(true, frontChoice.isSelected());
        eq(true, busChoice.performClick());
        eq(LayoutChoice.BUS, preference.get());
        eq(true, busChoice.isSelected());
        eq(View.GONE, frontPage.getVisibility());
        eq(View.VISIBLE, bus.getVisibility());

        NewspaperSummary.Lane macLane = lane("gpu", "Mac model", "Paused", "First answer");
        NewspaperSummary.Lane phoneLane = lane("phone", "Phone model", "Done", "Phone answer");
        BusSpineModel.Stop mac = BusSpineModel.fromLane(BusSpineModel.Kind.MAC_MODEL, macLane);
        List<BusSpineModel.Stop> phones = BusSpineModel.phoneStops(
                Collections.singletonList(phoneLane), cover);
        List<BusSpineModel.Stop> stops = cover
                ? BusSpineModel.cover(mac, phones, false, "", false, 144, 1.5f)
                : BusSpineModel.full(mac, "Fold", phones, false, "", false, false);
        bus.setStops(stops, 0xffffffff, 0xff000000, 0xff008000, 0xffaa0000, 1.5f, 16, 12);
        TextView macRow = (TextView) bus.getChildAt(0);
        TextView phoneRow = (TextView) bus.getChildAt(stops.size() - 1);
        LaneFrameClock clock = new LaneFrameClock();
        clock.observe("gpu", "answer-id", ScoreboardLedger.State.WORKING, 0);
        clock.observe("gpu", "answer-id", ScoreboardLedger.State.PAUSED, 600);
        FrameStatePolicy.Frame frozen = clock.frame("gpu", mac.frameState, true, false, 900);
        eq(90f, frozen.phaseDegrees);
        bus.updateFrame(0, frozen);
        bus.updateFrame(stops.size() - 1, clock.frame(
                "phone", phones.get(0).frameState, false, false, 900));

        eq(true, frontChoice.performClick());
        eq(View.VISIBLE, frontPage.getVisibility());
        eq(View.GONE, bus.getVisibility());
        eq(true, busChoice.performClick());
        eq(true, new DisplayLayoutSlot(preference, frontPage, bus).showsBus());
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
        eq(frozen.phaseDegrees, clock.frame("gpu", mac.frameState, true, false, 4900).phaseDegrees);
        clock.observe("gpu", "answer-id", ScoreboardLedger.State.WORKING, 5000);
        eq(90f, clock.frame("gpu", mac.frameState, false, false, 5000).phaseDegrees);
        eq(180f, clock.frame("gpu", mac.frameState, false, false, 5600).phaseDegrees);
        eq(0f, clock.frame("gpu", mac.frameState, false, true, 5600).phaseDegrees);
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
