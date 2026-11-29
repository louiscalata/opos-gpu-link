package os.opos.launcher;

import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class HeatMeterTest {
    public static void main(String[] args) throws Exception {
        check(HeatMeter.cool(0) && HeatMeter.cool(1), "0 and 1 are cool");
        check(!HeatMeter.cool(2) && !HeatMeter.hot(2), "warm stays neutral");
        for (int s = 3; s <= 6; s++) {
            check(!HeatMeter.cool(s), "hot is not cool: " + s);
            check(HeatMeter.hot(s), "hot is red: " + s);
        }
        for (int s : new int[] {-1, 0, 1, 2, 7}) {
            check(!HeatMeter.hot(s), "only 3 through 6 are hot: " + s);
        }
        check(!HeatMeter.cool(-1) && !HeatMeter.known(-1) && !HeatMeter.known(7), "unknown hidden");
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (int status = 0; status <= 1; status++) {
                equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(status));
                equal(palette.ink(), palette.colorForTone(HeatMeter.tone(status)));
            }
            equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(2));
            equal(palette.ink(), palette.colorForTone(HeatMeter.tone(2)));
            for (int status = 3; status <= 6; status++) {
                equal(UiPalette.Tone.ERROR, HeatMeter.tone(status));
                equal(palette.error(), palette.colorForTone(HeatMeter.tone(status)));
            }
            for (int status : new int[] {-1, 7}) {
                equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(status));
            }
        }
        Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                Path.of("app/src/main/res/values/strings.xml").toFile());
        String[] words = array(strings, "heat_words");
        String label = string(strings, "heat_label");
        String compact = string(strings, "heat_label_compact");
        equal("● Phone cool", String.format(label, HeatMeter.word(0, words)));
        equal("● Phone cool", String.format(label, HeatMeter.word(1, words)));
        equal("● Phone warm", String.format(label, HeatMeter.word(2, words)));
        equal("● Phone hot", String.format(label, HeatMeter.word(3, words)));
        equal("● Phone very hot", String.format(label, HeatMeter.word(4, words)));
        equal("● Phone too hot", String.format(label, HeatMeter.word(5, words)));
        equal("● Phone too hot", String.format(label, HeatMeter.word(6, words)));
        equal("● too hot", String.format(compact, HeatMeter.word(5, words)));
        equal("● warm", String.format(compact, HeatMeter.word(2, words)));
        equal("● cool", String.format(compact, HeatMeter.word(0, words)));
        check(TypeConfig.body().size(false) > TypeConfig.subheader().size(false)
                && TypeConfig.body().size(true) > TypeConfig.subheader().size(true),
                "meter reads bigger than status");
        equal("", HeatMeter.word(-1, words));
        equal("", HeatMeter.word(9, words));
        equal("Phone is hot",
                String.format(string(strings, "heat_description"), HeatMeter.word(3, words)));
        System.out.println("HeatMeterTest OK");
    }

    private static String string(Document strings, String name) {
        NodeList nodes = strings.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("name"))) return element.getTextContent();
        }
        throw new AssertionError("Missing string: " + name);
    }

    private static String[] array(Document strings, String name) {
        NodeList arrays = strings.getElementsByTagName("string-array");
        for (int i = 0; i < arrays.getLength(); i++) {
            Element element = (Element) arrays.item(i);
            if (!name.equals(element.getAttribute("name"))) continue;
            NodeList items = element.getElementsByTagName("item");
            String[] values = new String[items.getLength()];
            for (int j = 0; j < values.length; j++) values[j] = items.item(j).getTextContent();
            return values;
        }
        throw new AssertionError("Missing string-array: " + name);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
