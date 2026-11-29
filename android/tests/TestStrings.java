package os.opos.launcher;

import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Reads values/strings.xml as written, without Android's escape handling. */
final class TestStrings {
    private static Document document;

    private TestStrings() {}

    static String string(String name) throws Exception {
        NodeList nodes = document().getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("name"))) return element.getTextContent();
        }
        throw new AssertionError("Missing string: " + name);
    }

    static String[] array(String name) throws Exception {
        NodeList arrays = document().getElementsByTagName("string-array");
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

    private static Document document() throws Exception {
        if (document == null) {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    Path.of("app/src/main/res/values/strings.xml").toFile());
        }
        return document;
    }
}
