#!/usr/bin/env python3
"""Regenerate the bundled Android font subsets from the original TTFs."""

import argparse
import io
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

import fontTools
from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables._g_l_y_f import Glyph, GlyphCoordinates
from fontTools.ttLib.tables.ttProgram import Program


ANDROID = Path(__file__).resolve().parents[1]
RES = ANDROID / "app/src/main/res"
SOURCE_REV = "4a4358c0013838b750b9ba3cc057c18f9f35276f"
FONTTOOLS_VERSION = "4.69.1"
# Added after the subsetting revision; bundled unmodified, so they have no original to regenerate from.
UNMODIFIED_FONTS = {
    "noto_serif_regular.ttf", "noto_serif_bold.ttf", "noto_serif_italic.ttf",
    "noto_serif_bold_italic.ttf",
    "liberation_mono_regular.ttf", "liberation_mono_bold.ttf",
    "opendyslexic_regular.otf", "opendyslexic_bold.otf",
    "atkinson_hyperlegible_regular.ttf", "atkinson_hyperlegible_bold.ttf",
}
UI_GLYPHS = " °±·×÷ΔΣΩαβγδεθλμπσω–—’•…←↑→↓↔↦⇐⇒⇔∀∂∃∈∏∑√∞∼≈≠≡≤≥⋯⌄─━■●○◐✓✕‖↻−"


def codepoints():
    strings = "".join(ET.parse(RES / "values/strings.xml").getroot().itertext())
    strings = re.sub(
        r"\\(u[0-9a-fA-F]{4}|.)",
        lambda match: chr(int(match[1][1:], 16)) if match[1].startswith("u")
        and len(match[1]) == 5 else {"n": "\n", "t": "\t", "r": "\r"}.get(match[1], match[1]),
        strings,
    )
    return (
        set(range(0x20, 0x7F))
        | set(range(0xA0, 0x180))
        | set(range(0x300, 0x370))
        | set(range(0x2010, 0x2028))
        | {ord(char) for char in strings + UI_GLYPHS if char not in "\n\r\t"}
    )


def add_half_circle(font):
    # The original circle has 16 outer points and 16 inner points.
    # Close the right half of its inner contour along the vertical diameter.
    circle = font["glyf"]["circle"]
    points, _, flags = circle.getCoordinates(font["glyf"])
    glyph = Glyph()
    glyph.numberOfContours = 2
    glyph.coordinates = GlyphCoordinates(list(points[:16]) + list(points[16:25]))
    glyph.endPtsOfContours = [15, 24]
    glyph.flags = flags[:25]
    glyph.program = Program()
    glyph.program.fromBytecode([])
    name = "uni25D0"
    font["glyf"][name] = glyph
    font["hmtx"][name] = font["hmtx"]["circle"]
    for cmap in font["cmap"].tables:
        if cmap.isUnicode():
            cmap.cmap[0x25D0] = name


def subset_font(path, source_dir, unicodes):
    if source_dir:
        source = (source_dir / path.name).read_bytes()
    else:
        source = subprocess.check_output(
            ["git", "show", f"{SOURCE_REV}:android/app/src/main/res/font/{path.name}"],
            cwd=ANDROID,
        )
    with TTFont(io.BytesIO(source), recalcTimestamp=False) as font:
        if path.name == "jetbrains_mono_medium.ttf":
            add_half_circle(font)
        if path.name.startswith("source_serif_"):
            for record in font["name"].names:
                if record.nameID in {1, 3, 4, 6, 16, 18, 20, 21, 25}:
                    record.string = (
                        record.toUnicode()
                        .replace("Source Serif", "OPOS Serif")
                        .replace("SourceSerif", "OPOSSerif")
                    )
        options = subset.Options()
        options.layout_features = ["*"]
        options.name_IDs = ["*"]
        shrink = subset.Subsetter(options=options)
        shrink.populate(unicodes=unicodes)
        shrink.subset(font)
        font.save(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-dir", type=Path, help="directory of original TTFs named as Android resources")
    args = parser.parse_args()
    if fontTools.__version__ != FONTTOOLS_VERSION:
        parser.error(f"install fonttools=={FONTTOOLS_VERSION}")
    unicodes = codepoints()
    for path in sorted((RES / "font").glob("*.ttf")):
        if path.name in UNMODIFIED_FONTS:
            continue  # Bundled as-is. See third_party/fonts/SOURCES.md.
        subset_font(path, args.source_dir, unicodes)


if __name__ == "__main__":
    main()
