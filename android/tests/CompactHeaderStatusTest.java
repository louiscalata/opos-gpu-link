package os.opos.launcher;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class CompactHeaderStatusTest {
    public static void main(String[] args) throws Exception {
        // The real gpu_paused string, read from strings.xml as AnswerFailureLabelTest does.
        String paused = string(Path.of("app/src/main/res/values/strings.xml"), "gpu_paused");
        equal("This phone: Working... · MacBook: Paused",
                CompactHeaderStatus.line("This phone", "Streaming…", "MacBook",
                        paused, paused));
        equal("This phone: Working... · MacBook: Working...",
                CompactHeaderStatus.line("This phone", "Thinking…", "MacBook",
                        "Streaming…", paused));
        equal("This phone: Ready · MacBook: Waiting for the MacBook",
                CompactHeaderStatus.line("This phone", "Ready", "MacBook",
                        "Waiting for the MacBook", paused));
        Map<String, String> states = new HashMap<>();
        states.put("m1", "Streaming…");
        states.put("g1", paused);
        equal("Streaming…", CompactHeaderStatus.selectedState(
                Arrays.asList("g1", "m1"), states, false, "Not asked this time", "Checking…"));
        equal(paused, CompactHeaderStatus.selectedState(
                Arrays.asList("g1", "m1"), states, true, "Not asked this time", "Checking…"));
        equal("Not asked this time", CompactHeaderStatus.selectedState(
                Arrays.asList("g1"), states, false, "Not asked this time", "Checking…"));
        equal("Checking…", CompactHeaderStatus.selectedState(
                Arrays.asList("gpu"), states, true, "Not asked this time", "Checking…"));
        System.out.println("CompactHeaderStatusTest: OK");
    }

    private static String string(Path file, String name) throws Exception {
        Document document;
        try (InputStream in = Files.newInputStream(file)) {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
        }
        NodeList nodes = document.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("name"))) return element.getTextContent();
        }
        throw new AssertionError("Missing string resource: " + name);
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
