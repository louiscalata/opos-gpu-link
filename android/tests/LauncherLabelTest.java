package os.opos.launcher;

import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class LauncherLabelTest {
    public static void main(String[] args) throws Exception {
        var manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Path.of("app/src/main/AndroidManifest.xml").toFile());
        Element application = (Element) manifest.getElementsByTagName("application").item(0);
        NodeList activities = application.getElementsByTagName("activity");
        for (int i = 0; i < activities.getLength(); i++) {
            Element activity = (Element) activities.item(i);
            if (!".MainActivity".equals(activity.getAttribute("android:name"))) continue;

            equal("launcher activity label", "@string/launcher_app_name",
                    activity.getAttribute("android:label"));
            equal("launcher name", "GPU Link", TestStrings.string("launcher_app_name"));
            equal("application label", "@string/app_name", application.getAttribute("android:label"));
            equal("application name", "OPOS GPU Link", TestStrings.string("app_name"));
            System.out.println("LauncherLabelTest: OK");
            return;
        }
        throw new AssertionError("MainActivity is missing from the manifest");
    }

    private static void equal(String label, String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }
}
