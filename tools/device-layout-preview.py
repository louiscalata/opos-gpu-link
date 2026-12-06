#!/usr/bin/env python3
"""Make clearly labelled, offline mock previews of the two-device layout.

These are drawings, not Android or Tk screenshots. The Android column threshold
is read from DeviceLayoutPolicy.java so the mock follows the host-tested rule.
No app, window, server, or device is started.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from html import escape
from pathlib import Path
import re
import shutil
import struct
import subprocess
import xml.etree.ElementTree as ET
import zlib


ROOT = Path(__file__).resolve().parents[1]
POLICY = ROOT / "android/app/src/main/java/os/opos/launcher/DeviceLayoutPolicy.java"
NOTES_SHEET = POLICY.with_name("NotesSheet.java")
STRINGS_XML = ROOT / "android/app/src/main/res/values/strings.xml"
MODELS_XML = ROOT / "android/app/src/main/res/layout/models.xml"
FONTS = ROOT / "android/app/src/main/res/font"

INNER_SIZE_PX = (1080, 2640)
INNER_PX_PER_DP = 420 / 160
COVER_SIZE_PX = (748, 720)
COVER_PX_PER_DP = 320 / 160

BLACK = "#000000"
WHITE = "#FFFFFF"
STROKE = WHITE
GREEN = "#3DDC84"  # UiPalette.OK_DARK; only a working link or live answer uses it.


def column_threshold() -> int:
    return android_int_constant(POLICY, "TWO_COLUMN_MIN_WIDTH_DP")


def android_int_constant(path: Path, name: str) -> int:
    source = path.read_text(encoding="utf-8")
    literal = r"\b{}\s*=\s*(\d+)\s*;"
    match = re.search(literal.format(re.escape(name)), source)
    if not match:
        alias = re.search(rf"\b{re.escape(name)}\s*=\s*(\w+)\.(\w+)\s*;", source)
        if alias:
            target_class, name = alias.groups()
            path = path.with_name(f"{target_class}.java")
            match = re.search(literal.format(re.escape(name)), path.read_text(encoding="utf-8"))
    if not match:
        raise RuntimeError(f"{path.stem}.{name} is missing")
    return int(match.group(1))


def column_count(width_dp: float, *, cover: bool, lane_count: int) -> int:
    # Match DeviceLayoutPolicy.columns, including its one-lane case.
    return 2 if not cover and width_dp >= column_threshold() and lane_count > 1 else 1


def band_weights() -> tuple[float, float, float]:
    """Use the phone, link, and computer weights from the actual Android XML."""
    android = "{http://schemas.android.com/apk/res/android}"
    wanted = ("device_phone", "device_link", "device_computer")
    weights = {}
    for item in ET.parse(MODELS_XML).getroot().iter():
        item_id = item.get(android + "id", "")
        if item_id.startswith("@+id/"):
            name = item_id[5:]
            if name in wanted:
                weights[name] = float(item.get(android + "layout_weight"))
    if set(weights) != set(wanted):
        raise RuntimeError("Android device band weights are incomplete")
    return tuple(weights[name] for name in wanted)


def place_preview_lanes() -> dict[str, str]:
    """Mirror DeviceLayoutPolicy.column for the preview cards."""
    return {name: "left" if side == "phone" else "right"
            for name, _, _, _, _, _, side in PREVIEW_CARDS}


@dataclass
class ConnectedDeviceLabels:
    phone_name: str
    link_line: str
    link_detail: str
    phone_kicker: str
    computer_kicker: str


def android_text_events(element: ET.Element, *, name: str) -> list[list[str]]:
    events = []

    def collect(node: ET.Element, in_xliff: bool = False) -> None:
        if node.text:
            events.append(["text", node.text])
        for child in node:
            xliff = child.tag == "{urn:oasis:names:tc:xliff:document:1.2}g"
            if xliff and in_xliff:
                raise RuntimeError(f"{name} has nested XLIFF g elements")
            span = not child.tag.startswith("{")
            if span:
                events.append(["span", ""])
            collect(child, in_xliff or xliff)
            if span:
                events.append(["span", ""])
            if child.tail:
                events.append(["text", child.tail])

    collect(element)
    text_events = [event for event in events if event[0] == "text"]
    if (text_events and not any(event[0] == "span" for event in events)
            and '"' not in "".join(event[1] for event in text_events)):
        text_events[0][1] = text_events[0][1].lstrip(" \t\r\n")
        text_events[-1][1] = text_events[-1][1].rstrip(" \t\r\n")
    return events


def _decode_styled_android_text(events: list[list[str]], *, name: str) -> str:
    parts = []
    quoted = last_space = False
    for kind, value in events:
        if kind == "span":
            quoted = last_space = False
            continue
        for match in re.finditer(r'\\(?:u[0-9a-fA-F]{1,4}|[\s\S])|[ \t\r\n]+|[\s\S]', value):
            token = match[0]
            if not quoted and token[0] in " \t\r\n":
                if not last_space:
                    parts.append(" ")
                last_space = True
                continue
            last_space = False
            if token == '"':
                quoted = not quoted
                continue
            if token == "'" and not quoted:
                raise RuntimeError(f"{name} has an unescaped apostrophe")
            if token == "\\":
                continue
            if token.startswith(r"\u"):
                if len(token) < 6 and match.end() != len(value):
                    raise RuntimeError(f"{name} has a malformed Unicode escape")
                token = chr(int(token[2:] or "0", 16))
            elif token.startswith("\\") and len(token) == 2:
                token = {"n": "\n", "t": "\t"}.get(token[1], token[1])
            parts.append(token)
    decoded = "".join(parts).encode("utf-16-le", errors="surrogatepass").decode(
        "utf-16-le", errors="surrogatepass")
    if re.search(r"[^\t\n\r\x20-\ud7ff\ue000-\ufffd\U00010000-\U0010ffff]", decoded):
        raise RuntimeError(f"{name} contains a character invalid in XML 1.0")
    return decoded


def _decode_plain_android_text(events: list[list[str]], *, name: str) -> str:
    parts = []
    quoted = pending_space = False
    text_event_index = 0
    for _, value in events:
        for match in re.finditer(r'\\(?:u[0-9a-fA-F]{4}|[\s\S])|[ \t\r\n]+|[\s\S]', value):
            token = match[0]
            if not quoted and token[0] in " \t\r\n":
                pending_space = bool(parts) or text_event_index > 0
                continue
            if pending_space:
                parts.append(" ")
                pending_space = False
            if token == '"':
                quoted = not quoted
                token = ""
            elif token == "'" and not quoted:
                raise RuntimeError(f"{name} has an unescaped apostrophe")
            elif token == "\\":
                continue
            elif token.startswith(r"\u"):
                if len(token) != 6:
                    raise RuntimeError(f"{name} has a malformed Unicode escape")
                codepoint = int(token[2:], 16)
                token = "" if 0xD800 <= codepoint <= 0xDFFF else chr(codepoint)
            elif token.startswith("\\") and len(token) == 2:
                token = {"n": "\n", "t": "\t"}.get(token[1], token[1])
            parts.append(token)
        text_event_index += 1

    decoded = "".join(parts)
    if re.search(r"[^\t\n\r\x20-\ud7ff\ue000-\ufffd\U00010000-\U0010ffff]", decoded):
        raise RuntimeError(f"{name} contains a character that SVG cannot represent (XML 1.0)")
    return decoded


def decode_android_element(element: ET.Element, *, name: str) -> str:
    events = android_text_events(element, name=name)
    if any(kind == "span" for kind, _ in events):
        return _decode_styled_android_text(events, name=name)
    return _decode_plain_android_text(events, name=name)


def decode_android_string(value: str, *, name: str) -> str:
    element = ET.Element("string")
    element.text = value
    return decode_android_element(element, name=name)


def connected_device_labels() -> ConnectedDeviceLabels:
    roots = [ET.parse(STRINGS_XML).getroot()]
    for path in sorted(STRINGS_XML.parent.glob("*.xml")):
        if path != STRINGS_XML:
            roots.append(ET.parse(path).getroot())
    names = ("device_phone_name", "device_link_connected",
             "device_phone_kicker", "device_computer_kicker")
    def resolve(name: str, chain: tuple[str, ...] = ()) -> str:
        if name in chain:
            raise RuntimeError(f"{name} has a circular string reference")
        candidates = [item for root in roots for item in root if item.get("name") == name
                      and (item.tag == "string" or (item.tag == "item" and item.get("type") == "string"))
                      and item.get("product") in (None, "", "default")]
        if not candidates:
            raise RuntimeError(f"{name} is missing from default values")
        if len(candidates) != 1:
            raise RuntimeError(f"{name} has duplicate default string resources")
        element = candidates[0]
        raw = "".join(element.itertext()).strip(" \t\r\n")
        has_span = any(not child.tag.startswith("{") for child in element.iter() if child is not element)
        if not has_span:
            if raw.startswith(("@", "?")):
                android_text_events(element, name=name)
            match = re.fullmatch(r"@string/([A-Za-z_][A-Za-z0-9_.]*)", raw)
            if match:
                return resolve(match[1], (*chain, name))
            reference = re.fullmatch(r"@([+*]?)(?:[^/:]+:)?([^/:]+)/(.+)", raw, re.DOTALL)
            resource_types = {"anim", "animator", "array", "attr", "bool", "color", "dimen", "drawable",
                              "font", "fraction", "id", "integer", "interpolator", "layout", "macro",
                              "menu", "mipmap", "navigation", "plurals", "raw", "string", "style",
                              "styleable", "transition", "xml", "configVarying", "^attr-private"}
            resource_type, separator, named_type = reference[2].partition(".") if reference else ("", "", "")
            unsupported = reference and resource_type in resource_types and (not separator or named_type) and (
                reference[1] != "+" or resource_type == "id")
            attribute = (re.fullmatch(r"\?(?:[^/:]+:)?attr/.+", raw, re.DOTALL)
                         or re.fullmatch(r"\?(?:[^/:]+:[^/]+|[^/:]+)", raw, re.DOTALL))
            if raw in ("@null", "@empty") or unsupported or attribute:
                raise RuntimeError(f"{name} uses an unsupported resource reference")
        if not len(element):
            return decode_android_string(element.text or "", name=name)
        return decode_android_element(element, name=name)

    labels = {}
    for name in names:
        labels[name] = resolve(name)
        if not labels[name].strip():
            raise RuntimeError(f"{name} must not be blank")
    lines = labels["device_link_connected"].split("\n")
    if len(lines) > 2 or not all(line.strip() for line in lines):
        raise RuntimeError("device_link_connected must have one or two lines")
    return ConnectedDeviceLabels(
        phone_name=labels["device_phone_name"],
        link_line=lines[0],
        link_detail=lines[1] if len(lines) == 2 else "",
        phone_kicker=labels["device_phone_kicker"],
        computer_kicker=labels["device_computer_kicker"],
    )


def cool_heat_label(*, compact: bool) -> str:
    strings = ET.parse(STRINGS_XML).getroot()
    label_name = "heat_label_compact" if compact else "heat_label"
    label = strings.findtext(f"string[@name='{label_name}']")
    word = strings.findtext("string[@name='heat_cool']")
    if label is None or word is None:
        raise RuntimeError("Heat label resources are missing from strings.xml")
    return label.replace("%1$s", word)


def heat_row(scene: "Scene", y: float, *, margin: float, scale: float,
             compact: bool = False) -> float:
    """Draw the cool phone reading on its own row, aligned like Android's heat view."""
    size = (14 if compact else 16) * scale
    scene.text(scene.width - margin, y, cool_heat_label(compact=compact),
               size=size, color=WHITE, face="small", anchor="end")
    return y + size


def wrap_words(text: str, max_width: float, size: float) -> list[str]:
    """Conservative fixed measure for the vector mock; the real views wrap text."""
    max_chars = max(12, int(max_width / (size * 0.54)))
    lines: list[str] = []
    line = ""
    for word in text.split():
        if line and len(line) + len(word) + 1 > max_chars:
            lines.append(line)
            line = word
        else:
            line = f"{line} {word}".strip()
    if line:
        lines.append(line)
    return lines


@dataclass
class Operation:
    kind: str
    args: tuple


class Scene:
    def __init__(self, width: int, height: int, background: str = BLACK):
        self.width, self.height = width, height
        self.background = background
        self.operations: list[Operation] = []

    def rect(self, x, y, width, height, *, fill=BLACK, stroke=None, radius=0):
        self.operations.append(Operation("rect", (x, y, width, height, fill, stroke, radius)))

    def line(self, x1, y1, x2, y2, *, color=STROKE, weight=1):
        self.operations.append(Operation("line", (x1, y1, x2, y2, color, weight)))

    def text(self, x, y, value, *, size, color=WHITE, face="body", anchor="start"):
        self.operations.append(Operation("text", (x, y, value, size, color, face, anchor)))

    def text_block(self, x, y, value, *, width, size, color=WHITE,
                   face="body", leading=1.35):
        for line in wrap_words(value, width, size):
            self.text(x, y, line, size=size, color=color, face=face)
            y += size * leading
        return y

    def svg(self) -> str:
        chunks = [
            f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.width}" '
            f'height="{self.height}" viewBox="0 0 {self.width} {self.height}">',
            f'<rect width="{self.width}" height="{self.height}" fill="{self.background}"/>',
        ]
        for op in self.operations:
            a = op.args
            if op.kind == "rect":
                x, y, w, h, fill, stroke, radius = a
                s = f' stroke="{stroke}" stroke-width="1"' if stroke else ""
                chunks.append(f'<rect x="{x:.1f}" y="{y:.1f}" width="{w:.1f}" '
                              f'height="{h:.1f}" rx="{radius:.1f}" fill="{fill}"{s}/>')
            elif op.kind == "line":
                x1, y1, x2, y2, color, weight = a
                chunks.append(f'<line x1="{x1:.1f}" y1="{y1:.1f}" x2="{x2:.1f}" '
                              f'y2="{y2:.1f}" stroke="{color}" stroke-width="{weight:.1f}"/>')
            else:
                x, y, value, size, color, face, anchor = a
                family = "serif" if face in {"head", "body"} else "sans-serif"
                weight = "600" if face == "head" else "500" if face == "small" else "400"
                chunks.append(f'<text x="{x:.1f}" y="{y + size:.1f}" '
                              f'font-family="{family}" font-size="{size:.1f}" '
                              f'font-weight="{weight}" fill="{color}" '
                              f'text-anchor="{anchor}">{escape(value)}</text>')
        chunks.append("</svg>")
        return "\n".join(chunks)


SHORT_ANSWER = "Words appear here as they arrive."

PREVIEW_CARDS = (
    ("AceInstruct 1.5B", "NVIDIA", "PHONE", False, True, SHORT_ANSWER, "phone"),
    ("Nemotron 3.5 Bolt", "NVIDIA", "MACBOOK GPU", False, True, SHORT_ANSWER, "computer"),
    ("Nemotron Mini 4B", "NVIDIA", "PHONE · m1", False, True, SHORT_ANSWER, "phone"),
    ("Qwen3.5-2B", "Qwen (Alibaba)", "PHONE · m2", False, True, SHORT_ANSWER, "phone"),
    ("LFM2 1.2B (baseline)", "Liquid AI", "PHONE · m3", True, False, SHORT_ANSWER, "phone"),
    ("Granite 4.1 3B", "IBM", "PHONE · m4", False, False, SHORT_ANSWER, "phone"),
)


def device_band(scene: Scene, y: float, *, margin: float, scale: float,
                compact: bool = False) -> float:
    """Phone panel stays left; connected computer stays right at every size."""
    labels = connected_device_labels()
    phone_weight, link_weight, computer_weight = band_weights()
    unit = (scene.width - 2 * margin) / sum((phone_weight, link_weight, computer_weight))
    width = phone_weight * unit
    gap = link_weight * unit
    right_width = computer_weight * unit
    height = (44 if compact else 64) * scale
    left_x = margin
    right_x = margin + width + gap
    scene.rect(left_x, y, width, height, stroke=STROKE)
    scene.rect(right_x, y, right_width, height, stroke=STROKE)
    small = (10 if compact else 11) * scale
    head = (17 if compact else 21) * scale
    if not compact:
        scene.text(left_x + 8 * scale, y + 6 * scale, labels.phone_kicker, size=small,
                   color=WHITE, face="small")
        scene.text(right_x + 8 * scale, y + 6 * scale, labels.computer_kicker, size=small,
                   color=WHITE, face="small")
    name_y = y + (24 if not compact else 10) * scale
    scene.text(left_x + 8 * scale, name_y, labels.phone_name, size=head, face="head")
    # The actual UI resolves the connected label. MacBook is source-derived from
    # computer_noun(); the mock makes no claim about the live machine name.
    scene.text(right_x + 8 * scale, name_y, "MacBook", size=head, face="head")
    center_y = y + height / 2
    link_center = left_x + width + gap / 2
    scene.text(link_center, center_y - (12 if labels.link_detail else 5) * scale, labels.link_line,
               size=small, color=GREEN, face="small", anchor="middle")
    if labels.link_detail:
        scene.text(link_center, center_y + 2 * scale, labels.link_detail,
                   size=small, color=GREEN, face="small", anchor="middle")
    return y + height


def article(scene: Scene, x: float, y: float, width: float, *, scale: float,
            name: str, maker: str, where: str, paragraphs: int,
            baseline: bool = False, live: bool = False,
            cover: bool = False, body_text: str | None = None) -> float:
    pad = 8 * scale
    head = (17 if cover else 21) * scale
    small = (10 if cover else 11) * scale
    body = (14 if cover else 17) * scale
    paragraph = body_text if body_text is not None else " ".join([SHORT_ANSWER] * paragraphs)
    lines = wrap_words(paragraph, width - 2 * pad, body)
    body_top = y + (55 if cover else 82) * scale
    bottom = body_top + len(lines) * body * 1.35 + (8 if cover else 17) * scale
    height = bottom - y
    scene.rect(x, y, width, height, stroke=STROKE)
    label = (where + " · BASELINE") if baseline else where
    scene.text(x + pad, y + 8 * scale, label,
               size=small, color=WHITE, face="small")
    scene.text(x + pad, y + (17 if cover else 26) * scale,
               name, size=head, face="head")
    scene.text(x + pad, y + (37 if cover else 51) * scale,
               maker, size=small, color=WHITE, face="small")
    if live:
        scene.text(x + width - pad, y + 8 * scale, "LIVE", size=small,
                   color=GREEN, face="small", anchor="end")
    rule_y = y + (50 if cover else 76) * scale
    scene.line(x + pad, rule_y, x + width - pad, rule_y)
    for line in lines:
        scene.text(x + pad, body_top, line, size=body, face="body")
        body_top += body * 1.35
    return y + height


def scroll_cue(scene: Scene, scale: float, margin: float) -> None:
    """A mock-only viewport cue when more answer cards continue below."""
    top = scene.height - 23 * scale
    scene.rect(0, top, scene.width, 23 * scale, fill=BLACK)
    scene.line(margin, top, scene.width - margin, top, color=STROKE)
    scene.text(scene.width / 2, top + 4 * scale, "Scroll for more answers",
               size=11 * scale, color=WHITE, face="small", anchor="middle")


def inner_scene(width: int, height: int, *, landscape: bool) -> Scene:
    scene = Scene(width, height)
    scale = INNER_PX_PER_DP
    width_dp = width / scale
    margin = 12 * scale
    small = 11 * scale
    head = 21 * scale
    scene.text(margin, 4 * scale, "MOCK PREVIEW · INNER LANDSCAPE" if landscape
               else "MOCK PREVIEW · INNER PORTRAIT", size=small, color=WHITE, face="small")
    scene.text(margin, 20 * scale, "GPU LINK",
               size=(28 if landscape else 34) * scale, face="head")
    heat_bottom = heat_row(scene, (52 if landscape else 65) * scale,
                           margin=margin, scale=scale)
    band_y = heat_bottom + 8 * scale
    bottom_band = device_band(scene, band_y, margin=margin, scale=scale)
    question_y = bottom_band + 10 * scale
    scene.text(margin, question_y, "YOUR QUESTION", size=small, color=WHITE,
               face="small")
    prompt_y = question_y + 18 * scale
    scene.text(margin, prompt_y, "What can this setup do?", size=head, face="head")
    top = prompt_y + head + 5 * scale
    count = column_count(width_dp, cover=False, lane_count=len(PREVIEW_CARDS))
    gap = 6 * scale
    if count == 2:
        col_width = (width - margin * 2 - gap) / 2
        left_x, right_x = margin, margin + col_width + gap
        next_y = {"left": top, "right": top}
        x_for = {"left": left_x, "right": right_x}
        placements = place_preview_lanes()
        for name, maker, where, baseline, live, sample, _side in PREVIEW_CARDS:
            column = placements[name]
            next_y[column] = article(scene, x_for[column], next_y[column], col_width,
                                     scale=scale, name=name, maker=maker, where=where,
                                     paragraphs=1, baseline=baseline, live=live,
                                     body_text=sample) + gap
        final_bottom = max(next_y.values()) - gap
    else:
        card_width = width - 2 * margin
        for name, maker, where, baseline, live, sample, _side in PREVIEW_CARDS:
            top = article(scene, margin, top, card_width, scale=scale,
                          name=name, maker=maker, where=where, paragraphs=1,
                          baseline=baseline, live=live, body_text=sample) + gap
        final_bottom = top - gap
    if final_bottom > scene.height - 23 * scale:
        scroll_cue(scene, scale, margin)
    return scene


def cover_scene() -> Scene:
    width, height = COVER_SIZE_PX
    scene = Scene(width, height)
    scale = COVER_PX_PER_DP
    margin = 12 * scale
    gap = 2 * scale
    scene.text(margin, 2 * scale, "MOCK PREVIEW · COVER",
               size=11 * scale, color=WHITE, face="small")
    scene.text(margin, 14 * scale, "GPU LINK", size=24 * scale, face="head")
    heat_bottom = heat_row(scene, 40 * scale, margin=margin, scale=scale, compact=True)
    composer_y, composer_h = heat_bottom + gap, 52 * scale
    button_w, button_gap = 84 * scale, 6 * scale
    prompt_w = width - 2 * margin - button_w - button_gap
    scene.rect(margin, composer_y, prompt_w, composer_h, stroke=STROKE)
    scene.text(margin + 10 * scale, composer_y + 16 * scale, "Ask the models…",
               size=14 * scale, color=WHITE, face="body")
    button_x = margin + prompt_w + button_gap
    scene.rect(button_x, composer_y, button_w, composer_h, fill=WHITE)
    scene.text(button_x + button_w / 2, composer_y + 17 * scale, "Send", size=17 * scale,
               color=BLACK, face="head", anchor="middle")

    band_bottom = device_band(scene, composer_y + composer_h + gap,
                              margin=margin, scale=scale, compact=True)
    article(scene, margin, band_bottom + gap, width - 2 * margin, scale=scale,
            name="Nemotron 3.5 Bolt", maker="NVIDIA", where="MACBOOK GPU",
            paragraphs=1, body_text="Words arrive here.", live=True, cover=True)

    summary_top = height - android_int_constant(NOTES_SHEET, "SUMMARY_MAX_COVER_DP") * scale
    notes_top = summary_top - android_int_constant(NOTES_SHEET, "TAB_TOUCH_DP") * scale
    scene.line(margin, notes_top, width - margin, notes_top, color=STROKE)
    scene.text(width / 2, notes_top + 16 * scale, "NOTES", size=10 * scale,
               face="small", anchor="middle")
    bottom_stroke_y = height - 1
    scene.rect(margin, summary_top, width - 2 * margin, bottom_stroke_y - summary_top,
               stroke=STROKE)
    summary_inset = 8 * scale
    scene.text(margin + summary_inset, summary_top + 6 * scale,
               "SUMMARY", size=10 * scale, face="small")
    scene.text_block(margin + summary_inset, summary_top + 22 * scale,
                     "Ask the models to compare their answers.",
                     width=width - 2 * (margin + summary_inset), size=14 * scale, face="body")
    return scene


def tk_scene() -> Scene:
    width, height = 1100, 720
    scene = Scene(width, height, background=WHITE)
    margin = 18
    scene.text(margin, 10, "MOCK PREVIEW · MAC COMPANION", size=11,
               color=BLACK, face="small")
    scene.text(margin, 35, "OPOS GPU Link", size=21, color=BLACK, face="head")
    band_y, band_height = 77, 72
    band_gap = 106
    panel_width = (width - 2 * margin - band_gap) / 2
    right_x = margin + panel_width + band_gap
    for x in (margin, right_x):
        scene.rect(x, band_y, panel_width, band_height,
                   fill=WHITE, stroke=BLACK)
    scene.text(margin + 12, band_y + 24, "Phone", size=21,
               color=BLACK, face="head")
    scene.text(right_x + 12, band_y + 24, "MacBook", size=21,
               color=BLACK, face="head")
    scene.text(width / 2, band_y + 20, "USB-C", size=11,
               color="#008000", face="small", anchor="middle")
    scene.text(width / 2, band_y + 39, "Connected", size=11,
               color="#008000", face="small", anchor="middle")
    status_y, status_height = 163, 484
    scene.rect(margin, status_y, width - 2 * margin, status_height,
               fill=WHITE, stroke=BLACK)
    scene.text(margin + 12, status_y + 10, "STATUS", size=11,
               color=BLACK, face="small")
    scene.text(margin + 12, status_y + 34,
               "Ready for questions on the phone.", size=17,
               color=BLACK, face="body")
    controls = ("Try again", "Remove model copies", "Stop GPU Link")
    button_gap = 8
    button_width = (width - 2 * margin - button_gap * 2) / 3
    for index, label in enumerate(controls):
        x = margin + index * (button_width + button_gap)
        scene.rect(x, 661, button_width, 42, fill=WHITE, stroke=BLACK)
        scene.text(x + button_width / 2, 673, label, size=11, color=BLACK,
                   face="small", anchor="middle")
    return scene


def _pillow_png(scene: Scene, output: Path) -> bool:
    try:
        from PIL import Image, ImageDraw, ImageFont
    except ImportError:
        return False
    image = Image.new("RGB", (scene.width, scene.height), scene.background)
    draw = ImageDraw.Draw(image)
    font_files = {
        "head": FONTS / "source_serif_subhead_semibold.ttf",
        "body": FONTS / "source_serif_text_regular.ttf",
        "small": FONTS / "inter_medium.ttf",
    }
    for op in scene.operations:
        a = op.args
        if op.kind == "rect":
            x, y, w, h, fill, stroke, radius = a
            draw.rounded_rectangle((x, y, x + w, y + h), radius=radius,
                                   fill=fill, outline=stroke, width=1)
        elif op.kind == "line":
            x1, y1, x2, y2, color, weight = a
            draw.line((x1, y1, x2, y2), fill=color, width=max(1, round(weight)))
        else:
            x, y, value, size, color, face, anchor = a
            font = ImageFont.truetype(str(font_files[face]), max(1, round(size)))
            if anchor == "middle":
                x -= draw.textlength(value, font=font) / 2
            elif anchor == "end":
                x -= draw.textlength(value, font=font)
            draw.text((x, y), value, fill=color, font=font)
    image.save(output)
    return True


def _png_chunk(kind: bytes, payload: bytes) -> bytes:
    data = kind + payload
    return struct.pack(">I", len(payload)) + data + struct.pack(">I", zlib.crc32(data))


def _stdlib_png(scene: Scene, output: Path) -> None:
    """Last-resort offline PNG: geometry and text blocks, with no font library."""
    width, height = scene.width, scene.height
    pixels = bytearray(bytes.fromhex(scene.background.lstrip("#")) * width * height)

    def color(hex_rgb):
        return bytes.fromhex(hex_rgb.lstrip("#"))

    def fill_rect(x0, y0, x1, y1, rgb):
        x0, x1 = max(0, int(x0)), min(width, int(x1))
        y0, y1 = max(0, int(y0)), min(height, int(y1))
        c = color(rgb)
        for yy in range(y0, y1):
            start = (yy * width + x0) * 3
            pixels[start:start + (x1 - x0) * 3] = c * (x1 - x0)

    def line(x0, y0, x1, y1, rgb, weight):
        steps = max(1, round(max(abs(x1 - x0), abs(y1 - y0))))
        for i in range(steps + 1):
            t = i / steps
            x = x0 + (x1 - x0) * t
            y = y0 + (y1 - y0) * t
            fill_rect(x, y, x + max(1, weight), y + max(1, weight), rgb)

    for op in scene.operations:
        a = op.args
        if op.kind == "rect":
            x, y, w, h, fill, stroke, _ = a
            fill_rect(x, y, x + w, y + h, fill)
            if stroke:
                line(x, y, x + w, y, stroke, 1)
                line(x, y + h, x + w, y + h, stroke, 1)
                line(x, y, x, y + h, stroke, 1)
                line(x + w, y, x + w, y + h, stroke, 1)
        elif op.kind == "line":
            line(*a)
        else:
            x, y, value, size, rgb, _, anchor = a
            # With no installed renderer, use one small bar per word.
            # The PNG still preserves the text measure and spacing.
            words = value.split()
            widths = [max(5, len(word) * size * 0.40) for word in words]
            total = sum(widths) + max(0, len(words) - 1) * size * 0.35
            if anchor == "middle":
                x -= total / 2
            elif anchor == "end":
                x -= total
            for word_width in widths:
                fill_rect(x, y + size * 0.47, x + word_width,
                          y + size * 0.59, rgb)
                x += word_width + size * 0.35

    raw = b"".join(b"\x00" + pixels[y * width * 3:(y + 1) * width * 3]
                   for y in range(height))
    header = b"\x89PNG\r\n\x1a\n"
    header += _png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
    output.write_bytes(header + _png_chunk(b"IDAT", zlib.compress(raw, 6))
                       + _png_chunk(b"IEND", b""))


def save(scene: Scene, output: Path) -> str:
    output.parent.mkdir(parents=True, exist_ok=True)
    if _pillow_png(scene, output):
        return "Pillow"
    renderer = shutil.which("rsvg-convert")
    if renderer:
        subprocess.run([renderer, "-o", str(output)], input=scene.svg().encode("utf-8"),
                       check=True)
        return "librsvg"
    _stdlib_png(scene, output)
    return "standard library"


def generate(output_dir: Path) -> list[tuple[Path, str]]:
    scenes = {
        "mock-inner-portrait.png": inner_scene(*INNER_SIZE_PX, landscape=False),
        "mock-inner-landscape.png": inner_scene(*reversed(INNER_SIZE_PX), landscape=True),
        "mock-cover.png": cover_scene(),
        "mock-mac-companion.png": tk_scene(),
    }
    return [(output_dir / name, save(scene, output_dir / name))
            for name, scene in scenes.items()]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    for path, renderer in generate(args.output_dir):
        print(f"{path}: mock PNG via {renderer}")


if __name__ == "__main__":
    main()
