package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public final class DeviceLayoutPolicyTest {
    public static void main(String[] args) throws Exception {
        eq(1, DeviceLayoutPolicy.columns(360, false, 4));
        eq(1, DeviceLayoutPolicy.columns(374, true, 4));
        eq(1, DeviceLayoutPolicy.columns(880, false, 1));
        eq(2, DeviceLayoutPolicy.columns(600, false, 2));
        eq(2, DeviceLayoutPolicy.columns(880, false, 4));
        eq(2, DeviceLayoutPolicy.columns(880, false, 2));
        eq(DeviceLayoutPolicy.Side.PHONE, DeviceLayoutPolicy.side("phone", ""));
        eq(DeviceLayoutPolicy.Side.PHONE, DeviceLayoutPolicy.side("m1", "phone"));
        eq(DeviceLayoutPolicy.Side.PHONE, DeviceLayoutPolicy.side("m4", ""));
        eq(DeviceLayoutPolicy.Side.COMPUTER, DeviceLayoutPolicy.side("gpu", ""));
        eq(DeviceLayoutPolicy.Side.COMPUTER, DeviceLayoutPolicy.side("g1", "pc"));
        eq(DeviceLayoutPolicy.Side.UNKNOWN, DeviceLayoutPolicy.side("other", ""));
        eq(DeviceLayoutPolicy.Side.PHONE,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.PHONE, 0, 1));
        eq(DeviceLayoutPolicy.Side.COMPUTER,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.COMPUTER, 1, 0));
        eq(DeviceLayoutPolicy.Side.PHONE,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.PHONE, 1, 0));
        eq(DeviceLayoutPolicy.Side.PHONE,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.PHONE, 3, 1));
        eq(DeviceLayoutPolicy.Side.PHONE,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.PHONE, 2, 1));
        eq(DeviceLayoutPolicy.Side.COMPUTER,
                DeviceLayoutPolicy.column(DeviceLayoutPolicy.Side.COMPUTER, 0, 3));
        eq(Arrays.asList("gpu", "phone", "m1", "m4"), DeviceLayoutPolicy.orderedPanes(
                Arrays.asList("phone", "m1", "gpu", "m4"), new HashMap<>()));
        eq(Arrays.asList("gpu", "phone", "m1", "m2", "m3", "m4", "g1"),
                DeviceLayoutPolicy.orderedPanes(
                        Arrays.asList("gpu", "phone", "m1", "m2", "m3", "m4", "g1"),
                        Collections.emptyMap()));
        eq(Arrays.asList("gpu", "m1", "m2", "m3", "m4"), DeviceLayoutPolicy.orderedPanes(
                Arrays.asList("m1", "gpu", "m2", "m3", "m4"), Collections.emptyMap()));
        eq(Arrays.asList("gpu", "phone"), DeviceLayoutPolicy.orderedPanes(
                Arrays.asList("phone", "gpu"), Collections.emptyMap()));
        eq(DeviceLayoutPolicy.LinkState.CABLE_OUT,
                DeviceLayoutPolicy.linkState(false, true, true, false, true));
        eq(DeviceLayoutPolicy.LinkState.PAUSED,
                DeviceLayoutPolicy.linkState(true, false, false, true, false));
        eq(DeviceLayoutPolicy.LinkState.ERROR,
                DeviceLayoutPolicy.linkState(true, false, false, false, true));
        eq(DeviceLayoutPolicy.LinkState.ERROR,
                DeviceLayoutPolicy.linkState(true, false, true, true, true));
        eq(DeviceLayoutPolicy.LinkState.CONNECTED,
                DeviceLayoutPolicy.linkState(true, true, false, false, false));
        eq(DeviceLayoutPolicy.LinkState.CONNECTED,
                DeviceLayoutPolicy.linkState(true, false, true, false, false));
        eq(DeviceLayoutPolicy.LinkState.WAITING,
                DeviceLayoutPolicy.linkState(null, true, true, false, false));
        for (int cableIndex = 0; cableIndex < 3; cableIndex++) {
            Boolean cable = cableIndex == 0 ? null : cableIndex == 1 ? Boolean.FALSE : Boolean.TRUE;
            for (int mask = 0; mask < 16; mask++) {
                boolean connected = (mask & 1) != 0;
                boolean paused = (mask & 2) != 0;
                boolean error = (mask & 4) != 0;
                boolean streaming = (mask & 8) != 0;
                DeviceLayoutPolicy.SnapshotState projection = DeviceLayoutPolicy.snapshotState(
                        cable, connected, paused, error, streaming);
                DeviceLayoutPolicy.LinkState expectedBand = error
                        ? DeviceLayoutPolicy.LinkState.ERROR : paused
                        ? DeviceLayoutPolicy.LinkState.PAUSED
                        : cable == Boolean.FALSE ? DeviceLayoutPolicy.LinkState.CABLE_OUT
                        : Boolean.TRUE.equals(cable) && (connected || streaming)
                        ? DeviceLayoutPolicy.LinkState.CONNECTED
                        : DeviceLayoutPolicy.LinkState.WAITING;
                eq(expectedBand, projection.band);
                String expectedLine = expectedBand == DeviceLayoutPolicy.LinkState.PAUSED
                        ? "Paused" : expectedBand == DeviceLayoutPolicy.LinkState.CABLE_OUT
                        ? "Disconnected" : expectedBand == DeviceLayoutPolicy.LinkState.ERROR
                        ? "Error" : expectedBand == DeviceLayoutPolicy.LinkState.CONNECTED
                        && streaming ? "Streaming"
                        : expectedBand == DeviceLayoutPolicy.LinkState.CONNECTED
                        ? "Connected" : "Waiting";
                eq(expectedLine, projection.status);
                eq(expectedLine.equals("Streaming") ? "Working" : expectedLine,
                        projection.lane);
            }
        }
        eq("Galaxy Z Flip 6",
                DeviceLayoutPolicy.phoneName(" Galaxy Z Flip 6 ", "SM-F741U", "Phone"));
        eq("SM-F741U", DeviceLayoutPolicy.phoneName("", "SM-F741U", "Phone"));
        eq("Kitchen Flip", DeviceLayoutPolicy.phoneName("Kitchen Flip", "SM-F741U", "Phone"));
        eq("Galaxy Z Flip 6", DeviceLayoutPolicy.phoneName("Galaxy Z Flip6", "SM-F741U", "Phone"));
        eq("Galaxy Z Flip 6",
                DeviceLayoutPolicy.phoneName("Galaxy\u00a0Z\u00a0Flip6", "SM-F741U", "Phone"));
        eq("SM-F741N", DeviceLayoutPolicy.phoneName("null", "SM-F741N", "Phone"));
        eq("Phone", DeviceLayoutPolicy.phoneName("\u00a0", null, "Phone"));
        eq("Pixel", DeviceLayoutPolicy.phoneName("", "Pixel", "Phone"));
        eq("Phone", DeviceLayoutPolicy.phoneName(null, null, TestStrings.string("device_phone_name")));
        DeviceLayoutPolicy.LinkState[] states = {
            DeviceLayoutPolicy.LinkState.CONNECTED, DeviceLayoutPolicy.LinkState.CABLE_OUT,
            DeviceLayoutPolicy.LinkState.PAUSED, DeviceLayoutPolicy.LinkState.ERROR,
            DeviceLayoutPolicy.LinkState.WAITING};
        int[] labels = {R.string.device_link_connected, R.string.device_link_cable_out,
            R.string.device_link_paused, R.string.device_link_error, R.string.device_link_waiting};
        int[] descriptions = {R.string.device_band_connected, R.string.device_band_cable_out,
            R.string.device_band_paused, R.string.device_band_error, R.string.device_band_waiting};
        for (int i = 0; i < states.length; i++) {
            eq(labels[i], DeviceLayoutPolicy.linkLabel(states[i]));
            eq(descriptions[i], DeviceLayoutPolicy.description(states[i]));
        }
        // Connection help and the right pane show every USB-C state on one line, spanned or not.
        String[] names = {"device_link_connected", "device_link_cable_out", "device_link_paused",
            "device_link_error", "device_link_waiting"};
        for (String name : names) {
            String label = TestStrings.string(name).replace("\\n", "\n");
            eq(true, label.contains("\n"));
            String flat = DeviceLayoutPolicy.oneLine(label);
            eq(false, flat.contains("\n"));
            eq(label.replace("\n", " "), flat);
        }
        eq("USB-C Cable out", DeviceLayoutPolicy.oneLine("USB-C\nCable out"));
        eq("USB-C Paused", DeviceLayoutPolicy.oneLine("\nUSB-C \r\n Paused\n"));
        eq("", DeviceLayoutPolicy.oneLine(null));
        eq("USB-C\\nConnected", TestStrings.string("device_link_connected"));
        eq("USB-C\\nCable out", TestStrings.string("device_link_cable_out"));
        eq("USB-C\\nPaused", TestStrings.string("device_link_paused"));
        eq("USB-C\\nError", TestStrings.string("device_link_error"));
        eq("USB-C\\nWaiting", TestStrings.string("device_link_waiting"));
        eq("Galaxy Z Flip 6 connected to MacBook Pro by USB-C", String.format(
                TestStrings.string("device_band_connected"), "Galaxy Z Flip 6", "MacBook Pro"));
        eq("Phone and MacBook: cable out",
                String.format(TestStrings.string("device_band_cable_out"), "Phone", "MacBook"));
        eq("Phone and MacBook: connection paused",
                String.format(TestStrings.string("device_band_paused"), "Phone", "MacBook"));
        eq("Phone and MacBook: connection error",
                String.format(TestStrings.string("device_band_error"), "Phone", "MacBook"));
        eq("Phone waiting for MacBook over USB-C",
                String.format(TestStrings.string("device_band_waiting"), "Phone", "MacBook"));
        Document layout = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                Path.of("app/src/main/res/layout/models.xml").toFile());
        eq("wrap_content", height(layout, "device_band"));
        eq("wrap_content", height(layout, "device_phone"));
        eq("wrap_content", height(layout, "device_computer"));
        // The page restores the reader's card itself, so the scroll view keeps no pixel position.
        eq("false", element(layout, "ScrollView", "results_scroll").getAttribute("android:saveEnabled"));
        for (String id : new String[]{"device_phone_kicker", "device_phone_name", "device_link",
                "device_computer_kicker", "device_computer_name"}) {
            Element label = element(layout, "TextView", id);
            for (String limit : new String[]{"android:singleLine", "android:maxLines",
                    "android:lines", "android:ellipsize"}) {
                eq("", label.getAttribute(limit));
            }
        }
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String bandMode = between(source, "private void applyDeviceBandMode()",
                "private void renderDeviceBand(");
        eq(false, bandMode.contains("setSingleLine(") || bandMode.contains("setEllipsize("));

        Element band = element(layout, "LinearLayout", "device_band");
        Element question = element(layout, QuestionHeadlineView.class.getName(), "question");
        eq(element(layout, "LinearLayout", "content"), band.getParentNode());
        eq(band.getParentNode(), question.getParentNode());
        eq(true, (band.compareDocumentPosition(question)
                & Node.DOCUMENT_POSITION_FOLLOWING) != 0);
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (DeviceLayoutPolicy.LinkState state : new DeviceLayoutPolicy.LinkState[]{
                    DeviceLayoutPolicy.LinkState.CONNECTED, DeviceLayoutPolicy.LinkState.PAUSED,
                    DeviceLayoutPolicy.LinkState.CABLE_OUT, DeviceLayoutPolicy.LinkState.WAITING}) {
                eq(palette.ink(), DeviceLayoutPolicy.linkColor(state, palette));
            }
            eq(palette.error(), DeviceLayoutPolicy.linkColor(DeviceLayoutPolicy.LinkState.ERROR,
                    palette));
            eq(false, palette.ok().equals(DeviceLayoutPolicy.linkColor(
                    DeviceLayoutPolicy.LinkState.CONNECTED, palette)));
        }
        System.out.println("DeviceLayoutPolicyTest: OK");
    }

    private static String height(Document layout, String id) {
        return element(layout, "LinearLayout", id).getAttribute("android:layout_height");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Missing method boundary: " + start);
        return source.substring(from, to);
    }

    private static Element element(Document layout, String tag, String id) {
        NodeList nodes = layout.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (("@+id/" + id).equals(element.getAttribute("android:id"))) return element;
        }
        throw new AssertionError("Missing layout id: " + id);
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
