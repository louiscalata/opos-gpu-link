import copy
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from play_manifest import transform

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "android/app/src/main/AndroidManifest.xml"
ANDROID = "{http://schemas.android.com/apk/res/android}"
NAME = ANDROID + "name"
INLINE = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.INTERNET" />
    <application>
        <!-- Keep this comment. -->
        <activity android:name=".GpuLinkActivity" android:exported="false"
            android:showWhenLocked="true" android:turnScreenOn="true" />
        <service android:name=".LinkWatcherService" android:foregroundServiceType="specialUse">
            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" />
        </service>
        <receiver android:name=".BootReceiver" />
        <receiver android:name=".OtherReceiver" />
    </application>
</manifest>"""


def parsed(text):
    return ET.fromstring(text, parser=ET.XMLParser(target=ET.TreeBuilder(insert_comments=True)))


def named(parent, tag, name):
    return [element for element in parent.findall(tag) if element.get(NAME) == name]


class PlayManifestTests(unittest.TestCase):
    def test_real_manifest_has_play_permissions_and_components(self):
        original = parsed(MANIFEST.read_text(encoding="utf-8"))
        result = parsed(transform(MANIFEST.read_text(encoding="utf-8")))
        original_permissions = {node.get(NAME) for node in original.findall("uses-permission")}
        result_permissions = {node.get(NAME) for node in result.findall("uses-permission")}
        self.assertNotIn("android.permission.ACCESS_NETWORK_STATE", original_permissions)
        original_service = named(original.find("application"), "service", ".LinkWatcherService")[0]
        self.assertEqual(original_service.get(ANDROID + "foregroundServiceType"), "specialUse")
        self.assertEqual(
            result_permissions,
            (
                original_permissions
                - {
                    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
                    "android.permission.RECEIVE_BOOT_COMPLETED",
                }
            )
            | {
                "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
                "android.permission.CHANGE_WIFI_MULTICAST_STATE",
                "android.permission.ACCESS_NETWORK_STATE",
            },
        )
        app = result.find("application")
        self.assertEqual(named(app, "receiver", ".BootReceiver"), [])
        self.assertEqual(len(named(app, "activity", ".MainActivity")), 1)
        service = named(app, "service", ".LinkWatcherService")[0]
        self.assertEqual(service.get(ANDROID + "foregroundServiceType"), "connectedDevice")
        self.assertEqual(named(service, "property", "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"), [])
        activity = named(app, "activity", ".GpuLinkActivity")[0]
        self.assertNotIn(ANDROID + "showWhenLocked", activity.attrib)
        self.assertNotIn(ANDROID + "turnScreenOn", activity.attrib)
        self.assertTrue(any(node.tag is ET.Comment and "Samsung Z Flip" in node.text for node in result.iter()))

    def test_inline_manifest_keeps_unrelated_nodes_and_attributes(self):
        result = parsed(transform(INLINE))
        app = result.find("application")
        self.assertEqual(len(named(result, "uses-permission", "android.permission.INTERNET")), 1)
        self.assertEqual(len(named(app, "receiver", ".OtherReceiver")), 1)
        self.assertEqual(named(app, "activity", ".GpuLinkActivity")[0].get(ANDROID + "exported"), "false")
        self.assertTrue(any(node.tag is ET.Comment and "Keep this comment" in node.text for node in app))

    def test_missing_or_duplicate_expected_elements_fail(self):
        targets = (
            ("manifest", "uses-permission", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE"),
            ("manifest", "uses-permission", "android.permission.RECEIVE_BOOT_COMPLETED"),
            ("application", "receiver", ".BootReceiver"),
            ("application", "service", ".LinkWatcherService"),
            ("application", "activity", ".GpuLinkActivity"),
            ("service", "property", "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"),
        )
        for parent_name, tag, name in targets:
            for duplicate in (False, True):
                with self.subTest(name=name, duplicate=duplicate):
                    root = parsed(INLINE)
                    app = root.find("application")
                    parent = {
                        "manifest": root,
                        "application": app,
                        "service": named(app, "service", ".LinkWatcherService")[0],
                    }[parent_name]
                    node = named(parent, tag, name)[0]
                    if duplicate:
                        parent.append(copy.deepcopy(node))
                    else:
                        parent.remove(node)
                    with self.assertRaises(ValueError):
                        transform(ET.tostring(root, encoding="unicode"))

    def test_conflicting_permissions_or_attributes_fail(self):
        for permission in (
            "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
            "android.permission.CHANGE_WIFI_MULTICAST_STATE",
            "android.permission.ACCESS_NETWORK_STATE",
        ):
            with self.subTest(permission=permission):
                root = parsed(INLINE)
                root.append(ET.Element("uses-permission", {NAME: permission}))
                with self.assertRaises(ValueError):
                    transform(ET.tostring(root, encoding="unicode"))
        for tag, attribute in (
            ("service", "foregroundServiceType"),
            ("activity", "showWhenLocked"),
            ("activity", "turnScreenOn"),
        ):
            for value in (None, "false"):
                with self.subTest(attribute=attribute, value=value):
                    root = parsed(INLINE)
                    node = root.find("application").find(tag)
                    if value is None:
                        del node.attrib[ANDROID + attribute]
                    else:
                        node.set(ANDROID + attribute, value)
                    with self.assertRaises(ValueError):
                        transform(ET.tostring(root, encoding="unicode"))

    def test_cli_exits_without_output_on_invalid_manifest(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "source.xml"
            output = Path(directory) / "play.xml"
            source.write_text(INLINE.replace('<receiver android:name=".BootReceiver" />', ""), encoding="utf-8")
            result = subprocess.run(
                [sys.executable, "-B", str(ROOT / "tools/play_manifest.py"), str(source), str(output)],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
