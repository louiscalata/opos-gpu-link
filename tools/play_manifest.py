"""Create the Play manifest from the sideload manifest."""

import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_URI = "http://schemas.android.com/apk/res/android"
ANDROID_NAME = f"{{{ANDROID_URI}}}name"
ET.register_namespace("android", ANDROID_URI)


def _one(elements, description):
    matches = list(elements)
    if len(matches) != 1:
        raise ValueError(f"expected one {description}, found {len(matches)}")
    return matches[0]


def _named(parent, tag, name):
    return [child for child in parent.findall(tag) if child.get(ANDROID_NAME) == name]


def _element(text, tag, name, paired=False):
    opening = (
        rf'<{tag}\b(?=[^>]*\bandroid:name\s*=\s*["\']{re.escape(name)}["\'])'
        r"[^>]*"
    )
    ending = rf"(?:/\s*>|>.*?</{tag}\s*>)" if paired else r"/\s*>"
    return _one(re.finditer(opening + ending, text, re.DOTALL), f"{name} XML element")


def _remove_line(text, match):
    line_start = text.rfind("\n", 0, match.start()) + 1
    line_end = text.find("\n", match.end())
    if not text[line_start : match.start()].strip() and line_end != -1 and not text[match.end() : line_end].strip():
        return text[:line_start] + text[line_end + 1 :]
    return text[: match.start()] + text[match.end() :]


def transform(text):
    parser = ET.XMLParser(target=ET.TreeBuilder(insert_comments=True))
    root = ET.fromstring(text, parser=parser)
    if root.tag != "manifest":
        raise ValueError("expected manifest root")

    _one(
        _named(root, "uses-permission", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE"),
        "FOREGROUND_SERVICE_SPECIAL_USE permission",
    )
    _one(
        _named(root, "uses-permission", "android.permission.RECEIVE_BOOT_COMPLETED"),
        "RECEIVE_BOOT_COMPLETED permission",
    )
    for name in (
        "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
        "android.permission.CHANGE_WIFI_MULTICAST_STATE",
        "android.permission.ACCESS_NETWORK_STATE",
    ):
        if _named(root, "uses-permission", name):
            raise ValueError(f"unexpected existing {name} permission")

    application = _one(root.findall("application"), "application")
    _one(_named(application, "receiver", ".BootReceiver"), "BootReceiver")
    service = _one(_named(application, "service", ".LinkWatcherService"), "LinkWatcherService")
    activity = _one(_named(application, "activity", ".GpuLinkActivity"), "GpuLinkActivity")
    service_type = f"{{{ANDROID_URI}}}foregroundServiceType"
    if service.get(service_type) != "specialUse":
        raise ValueError("expected LinkWatcherService specialUse foreground service type")
    _one(
        _named(service, "property", "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"),
        "PROPERTY_SPECIAL_USE_FGS_SUBTYPE property",
    )
    for name in ("showWhenLocked", "turnScreenOn"):
        if activity.get(f"{{{ANDROID_URI}}}{name}") != "true":
            raise ValueError(f"expected GpuLinkActivity android:{name}=true")

    special = _element(text, "uses-permission", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
    line_start = text.rfind("\n", 0, special.start()) + 1
    indent = text[line_start : special.start()]
    if indent.strip():
        indent = ""
    original = special.group()
    replacement = (
        original.replace("FOREGROUND_SERVICE_SPECIAL_USE", "FOREGROUND_SERVICE_CONNECTED_DEVICE")
        + "\n"
        + indent
        + original.replace("FOREGROUND_SERVICE_SPECIAL_USE", "CHANGE_WIFI_MULTICAST_STATE")
        + "\n"
        + indent
        + original.replace("FOREGROUND_SERVICE_SPECIAL_USE", "ACCESS_NETWORK_STATE")
    )
    text = text[: special.start()] + replacement + text[special.end() :]
    text = _remove_line(text, _element(text, "uses-permission", "android.permission.RECEIVE_BOOT_COMPLETED"))
    text = _remove_line(text, _element(text, "receiver", ".BootReceiver", paired=True))

    service_match = _element(text, "service", ".LinkWatcherService", paired=True)
    service_text = service_match.group()
    service_text, count = re.subn(
        r'(android:foregroundServiceType\s*=\s*["\'])specialUse(["\'])', r"\1connectedDevice\2", service_text
    )
    if count != 1:
        raise ValueError("expected one specialUse foreground service type XML attribute")
    service_text = _remove_line(
        service_text, _element(service_text, "property", "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE")
    )
    text = text[: service_match.start()] + service_text + text[service_match.end() :]

    activity_match = _element(text, "activity", ".GpuLinkActivity")
    activity_text = activity_match.group()
    for name in ("showWhenLocked", "turnScreenOn"):
        activity_text, count = re.subn(rf'\s+android:{name}\s*=\s*["\']true["\']', "", activity_text)
        if count != 1:
            raise ValueError(f"expected one android:{name} XML attribute")
    text = text[: activity_match.start()] + activity_text + text[activity_match.end() :]

    return text


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.write_text(transform(args.input.read_text(encoding="utf-8")), encoding="utf-8")


if __name__ == "__main__":
    main()
