package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class BusSpineLayoutTest {
    public static void main(String[] args) throws Exception {
        reorderedTap();
        retainedRows();
        orderingAndCableCopy();
        coverFitsAtFontScales();
        contentDescription();
        parallelGroups();
        activePhoneLeadsOnlyOnCover();
        coverRowLimit();
        System.out.println("BusSpineLayoutTest: OK");
    }

    private static void coverRowLimit() {
        BusSpineLayout layout = new BusSpineLayout(new android.content.Context(), true, stop -> {});
        List<BusSpineModel.Stop> stops = List.of(
                stop(BusSpineModel.Kind.MAC_MODEL, "Bolt"),
                stop(BusSpineModel.Kind.PHONE_MODEL, "Ace"));
        layout.setStops(stops, 0, 0, 0, 0, 1, 16, 12);
        layout.limitCoverRows(1);
        check(layout.getChildAt(0).getVisibility() == android.view.View.VISIBLE);
        check(layout.getChildAt(1).getVisibility() == android.view.View.VISIBLE);
        DesignTokens.active = DesignTokens.OPTION_C;
        layout.limitCoverRows(1);
        check(layout.getChildAt(0).getVisibility() == android.view.View.VISIBLE);
        check(layout.getChildAt(1).getVisibility() == android.view.View.GONE);
        layout.setStops(stops, 0, 0, 0, 0, 1, 16, 12);
        check(layout.getChildAt(1).getVisibility() == android.view.View.GONE);
        DesignTokens.active = null;
    }

    private static void retainedRows() {
        BusSpineModel.Stop active = new BusSpineModel.Stop(BusSpineModel.Kind.MAC_MODEL,
                "Bolt", "Answering", "1.2 s", 2, "kept text", false,
                FrameStatePolicy.State.ANSWERING);
        BusSpineModel.Stop retained = active.lastReceived("Last received");
        eq("kept text", retained.fullAnswer);
        eq("Bolt, Last received, 1.2 s, 2 words", retained.contentDescription());
        check(!FrameStatePolicy.resolve(retained.frameState, false, false, 0, 0).animated);
        BusSpineModel.Stop done = new BusSpineModel.Stop(BusSpineModel.Kind.MAC_MODEL,
                "Bolt", "Done", "1.2 s", 2, "kept text", false, FrameStatePolicy.State.DONE);
        eq(done, done.lastReceived("Last received"));
    }

    private static void reorderedTap() {
        java.util.ArrayList<String> clicked = new java.util.ArrayList<>();
        BusSpineLayout layout = new BusSpineLayout(new android.content.Context(),
                false, stop -> clicked.add(stop.pane));
        BusSpineModel.Stop first = BusSpineModel.fromLane(BusSpineModel.Kind.PHONE_MODEL,
                new NewspaperSummary.Lane("First", "", "Queued", null, null,
                        true, 0, false, null, false, "phone"));
        BusSpineModel.Stop second = BusSpineModel.fromLane(BusSpineModel.Kind.PHONE_MODEL,
                new NewspaperSummary.Lane("Second", "", "Queued", null, null,
                        true, 0, false, null, false, "m1"));
        layout.setStops(List.of(first, second), 0, 0, 0, 0, 1, 16, 12);
        android.view.View old = layout.getChildAt(0);
        layout.setStops(List.of(second, first), 0, 0, 0, 0, 1, 16, 12);
        old.performClick();
        eq(List.of(), clicked);
        layout.getChildAt(0).performClick();
        eq(List.of("m1"), clicked);
    }

    private static void parallelGroups() {
        BusSpineModel.Stop mac = stop(BusSpineModel.Kind.MAC_MODEL, "Bolt");
        BusSpineModel.Stop phone = stop(BusSpineModel.Kind.PHONE_MODEL, "Ace");
        eq(List.of(mac, phone), BusSpineModel.mixed(mac, List.of(phone)));
        check(!BusSpineModel.parallelGroups(350, 0.8f));
        check(BusSpineModel.parallelGroups(500, 0.8f));
        check(!BusSpineModel.parallelGroups(500, 1.5f));
        check(BusSpineModel.parallelGroups(600, 1.5f));
    }

    private static void orderingAndCableCopy() throws Exception {
        BusSpineModel.Stop mac = stop(BusSpineModel.Kind.MAC_MODEL, "Nemotron Bolt");
        List<BusSpineModel.Stop> phones = Arrays.asList(
                stop(BusSpineModel.Kind.PHONE_MODEL, "Gemini 3"),
                stop(BusSpineModel.Kind.PHONE_MODEL, "Claude Sonnet"));
        String template = TestStrings.string("bus_phone_label");
        String fallback = TestStrings.string("device_phone_name");
        String phoneLabel = BusSpineModel.phoneLabel("Louis' Z Flip6", template, fallback);
        eq("Phone · Galaxy Z Fold8", BusSpineModel.phoneLabel("Galaxy Z Fold8", template, fallback));
        String blankModel = DeviceLayoutPolicy.phoneName("", "\u00a0", fallback);
        for (String name : new String[] {"", " \t", blankModel}) {
            List<BusSpineModel.Stop> blank = BusSpineModel.full(mac,
                    BusSpineModel.phoneLabel(name, template, fallback), phones, true, "", false, false);
            eq("Phone", blank.get(2).model);
            check(blank.get(2).contentDescription().startsWith("Phone, "));
        }
        List<BusSpineModel.Stop> full = BusSpineModel.full(mac, phoneLabel, phones,
                false, "482 913", false, false);
        eq(Arrays.asList("Nemotron Bolt", "Paused", "Phone · Louis' Z Flip6", "Gemini 3", "Claude Sonnet"),
                labels(full));
        eq(FrameStatePolicy.State.PAUSED, full.get(1).frameState);
        List<BusSpineModel.Stop> pairing = BusSpineModel.full(mac, phoneLabel, phones,
                false, "482 913", true, false);
        eq("Pairing… 482 913", pairing.get(1).model);
        eq("Pairing", pairing.get(1).state);
        eq("Pairing", BusSpineModel.full(mac, phoneLabel, phones,
                true, "482 913", true, false).get(1).state);
        eq(FrameStatePolicy.State.CONNECTED, BusSpineModel.full(mac, phoneLabel, phones,
                true, "", false, false).get(1).frameState);
    }

    private static void coverFitsAtFontScales() {
        BusSpineModel.Stop mac = stop(BusSpineModel.Kind.MAC_MODEL, "Nemotron Bolt");
        List<BusSpineModel.Stop> phones = Arrays.asList(
                stop(BusSpineModel.Kind.PHONE_MODEL, "Gemini 3"),
                stop(BusSpineModel.Kind.PHONE_MODEL, "Claude Sonnet"),
                stop(BusSpineModel.Kind.PHONE_MODEL, "GPT"));
        for (float scale : new float[] {0.8f, 1.5f}) {
            int rowHeight = BusSpineModel.coverRowHeightDp(scale);
            eq(0, BusSpineModel.cover(mac, phones, true, "", false,
                    rowHeight - 1, scale).size());
            List<BusSpineModel.Stop> twoRows = BusSpineModel.cover(mac, phones,
                    true, "", false, rowHeight * 2, scale);
            eq(2, twoRows.size());
            eq(BusSpineModel.Kind.MAC_MODEL, twoRows.get(0).kind);
            eq(BusSpineModel.Kind.PHONE_MODEL, twoRows.get(1).kind);
            List<BusSpineModel.Stop> threeRows = BusSpineModel.cover(mac, phones,
                    true, "", false, rowHeight * 3, scale);
            eq(3, threeRows.size());
            eq(BusSpineModel.Kind.CABLE, threeRows.get(1).kind);
            List<BusSpineModel.Stop> fourRows = BusSpineModel.cover(mac, phones,
                    true, "", false, rowHeight * 4, scale);
            eq(BusSpineModel.Kind.MORE, fourRows.get(3).kind);
            int available = BusSpineModel.minimumCoverHeightDp(scale);
            List<BusSpineModel.Stop> cover = BusSpineModel.cover(mac, phones,
                    true, "", false, available, scale);
            check(cover.size() >= 3);
            eq(BusSpineModel.Kind.MAC_MODEL, cover.get(0).kind);
            eq(BusSpineModel.Kind.CABLE, cover.get(1).kind);
            eq(BusSpineModel.Kind.PHONE_MODEL, cover.get(2).kind);
            check(cover.size() * BusSpineModel.coverRowHeightDp(scale) <= available);
        }
    }

    private static void activePhoneLeadsOnlyOnCover() {
        List<NewspaperSummary.Lane> queue = Arrays.asList(
                new NewspaperSummary.Lane("First", "", "Queued", null),
                new NewspaperSummary.Lane("Second", "Partial answer", "Streaming…", null),
                new NewspaperSummary.Lane("Third", "", "Queued", null));
        eq(Arrays.asList("First", "Second", "Third"),
                labels(BusSpineModel.phoneStops(queue, false)));
        eq(Arrays.asList("Second", "First", "Third"),
                labels(BusSpineModel.phoneStops(queue, true)));
    }

    private static void contentDescription() {
        BusSpineModel.Stop stop = new BusSpineModel.Stop(BusSpineModel.Kind.PHONE_MODEL,
                "Gemini 3", "Answering", "1.2 s", 34, "Full answer body",
                "Answer excerpt", false,
                FrameStatePolicy.State.ANSWERING);
        eq("Gemini 3, Answering, 1.2 s, 34 words", stop.contentDescription());
        eq("Full answer body", stop.fullAnswer);
        BusSpineModel.Stop done = BusSpineModel.fromLane(BusSpineModel.Kind.PHONE_MODEL,
                new NewspaperSummary.Lane("Gemini 3", "body", "Done", 1200L, 1200L,
                        true, 34, false, null, false, "phone"));
        eq("Gemini 3, done, 1.2 s, 34 words", done.contentDescription());
    }

    private static List<String> labels(List<BusSpineModel.Stop> stops) {
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        for (BusSpineModel.Stop stop : stops) labels.add(stop.model);
        return labels;
    }

    private static BusSpineModel.Stop stop(BusSpineModel.Kind kind, String model) {
        return new BusSpineModel.Stop(kind, model, "Queued", "—", 0, "", false,
                FrameStatePolicy.State.QUEUED);
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
