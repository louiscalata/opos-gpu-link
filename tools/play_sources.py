"""Copy the app's Java sources for the Play bundle, with the Play flag turned on."""

import argparse
import re
import shutil
from pathlib import Path

FLAVOR = Path("os/opos/launcher/AppFlavor.java")
SIDELOAD = "    static final boolean PLAY = false;\n"
PLAY = "    static final boolean PLAY = true;\n"
DECLARED = re.compile(r"^\s*(?:\w+\s+)*boolean\s+PLAY\b", re.MULTILINE)


def play_flavor(source):
    """Return AppFlavor.java with PLAY set to true; refuse anything but one exact sideload line."""
    if source.count(SIDELOAD) != 1 or len(DECLARED.findall(source)) != 1:
        raise ValueError("expected one 'static final boolean PLAY = false;' line in AppFlavor.java")
    return source.replace(SIDELOAD, PLAY)


def copy_sources(source_root, output_root):
    """Copy the source tree to output_root, which must not exist, and turn the Play flag on there."""
    source_root, output_root = Path(source_root), Path(output_root)
    flavor = source_root / FLAVOR
    text = play_flavor(flavor.read_text(encoding="utf-8"))
    shutil.copytree(source_root, output_root)
    (output_root / FLAVOR).write_text(text, encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source_root", help="android/app/src/main/java")
    parser.add_argument("output_root", help="a directory that does not exist yet")
    args = parser.parse_args()
    copy_sources(args.source_root, args.output_root)


if __name__ == "__main__":
    main()
