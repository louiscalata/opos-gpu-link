"""Verify that the built APK contains the original full font license files."""

from pathlib import Path
import sys
from zipfile import ZipFile


def check_font_licenses(apk_path):
    source_root = Path(__file__).resolve().parents[1] / "third_party" / "fonts"
    licenses = sorted(source_root.glob("*/*"))
    if not licenses:
        raise AssertionError("No source font licenses found")
    with ZipFile(apk_path) as apk:
        for source in licenses:
            family = source.parent.name.replace("-", "_")
            entry = f"res/raw/ofl_{family}.txt"
            if apk.read(entry) != source.read_bytes():
                raise AssertionError(f"{entry} differs from {source}")
    print(f"APK_FONT_LICENSES_VERIFIED={len(licenses)}")


if __name__ == "__main__":
    check_font_licenses(sys.argv[1])
