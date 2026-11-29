package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class AppDataProtectionTest {
    private static final String PERMISSION = "os.opos.launcher.permission.CABLE_STATE";

    public static void main(String[] args) throws Exception {
        Document manifest = xml("app/src/main/AndroidManifest.xml");
        equal("adjustResize", named(manifest, "activity", ".MainActivity")
                .getAttribute("android:windowSoftInputMode"));
        Element prompt = named(manifest, "activity", ".GpuLinkActivity");
        equal("true", prompt.getAttribute("android:showWhenLocked"));
        equal("true", prompt.getAttribute("android:turnScreenOn"));
        Element permission = named(manifest, "permission", PERMISSION);
        equal("signature", permission.getAttribute("android:protectionLevel"));
        named(manifest, "uses-permission", PERMISSION);

        String service = Files.readString(
                Path.of("app/src/main/java/os/opos/launcher/LinkWatcherService.java"));
        check(service.contains("CABLE_PERMISSION = \"" + PERMISSION + "\""),
                "service names the manifest permission");
        check(Pattern.compile("sendBroadcast\\(new Intent\\(ACTION_CABLE_CHANGED\\)\\s*"
                + "\\.setPackage\\(getPackageName\\(\\)\\)").matcher(service).find(),
                "cable broadcast is sent only to this app");
        String activity = Files.readString(
                Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        check(Pattern.compile("if \\(Build\\.VERSION\\.SDK_INT >= 33\\) \\{\\s*"
                + "registerReceiver\\(cableReceiver, filter, Context\\.RECEIVER_NOT_EXPORTED\\);"
                + "\\s*\\} else \\{\\s*"
                + "registerReceiver\\(cableReceiver, filter, LinkWatcherService\\.CABLE_PERMISSION, "
                + "null\\);\\s*\\}").matcher(activity).find(),
                "cable receiver is not exported on API 33+ and needs the signature permission"
                        + " on API 29-32");
        check(!activity.contains("registerReceiver(cableReceiver, filter);"),
                "no exported cable receiver");

        Element application = (Element) manifest.getElementsByTagName("application").item(0);
        equal("false", application.getAttribute("android:allowBackup"));
        equal("@xml/data_extraction_rules",
                application.getAttribute("android:dataExtractionRules"));
        Document rules = xml("app/src/main/res/xml/data_extraction_rules.xml");
        NodeList transfers = rules.getElementsByTagName("device-transfer");
        equal(1, transfers.getLength());
        equal(0, ((Element) transfers.item(0)).getElementsByTagName("include").getLength());
        Set<String> excluded = new HashSet<>();
        NodeList excludes = ((Element) transfers.item(0)).getElementsByTagName("exclude");
        for (int i = 0; i < excludes.getLength(); i++) {
            Element exclude = (Element) excludes.item(i);
            if (".".equals(exclude.getAttribute("path"))) {
                excluded.add(exclude.getAttribute("domain"));
            }
        }
        check(excluded.contains("file"), "pairing key is not transferred");
        check(excluded.contains("sharedpref"), "History is not transferred");
        check(excluded.containsAll(Set.of("root", "database", "external", "device_root",
                "device_file", "device_database", "device_sharedpref")),
                "no app data is transferred");
        System.out.println("AppDataProtectionTest: OK");
    }

    private static Document xml(String path) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Path.of(path).toFile());
    }

    private static Element named(Document document, String tag, String name) {
        NodeList nodes = document.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("android:name"))) return element;
        }
        throw new AssertionError("Missing <" + tag + "> " + name);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
