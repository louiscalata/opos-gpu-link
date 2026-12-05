"""Offline checks for the four static layout mocks."""

import importlib.util
import struct
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from xml.etree import ElementTree as ET

SCRIPT = Path(__file__).with_name("device-layout-preview.py")
SPEC = importlib.util.spec_from_file_location("device_layout_preview", SCRIPT)
preview = importlib.util.module_from_spec(SPEC)
import sys

sys.modules[SPEC.name] = preview
SPEC.loader.exec_module(preview)


def rect_before_heading(scene, heading):
    index = next(i for i, op in enumerate(scene.operations)
                 if op.kind == "text" and op.args[2] == heading)
    return next(op.args for op in reversed(scene.operations[:index])
                if op.kind == "rect")


def connected_svg_labels(scene):
    return [element.text for element in ET.fromstring(scene.svg().encode("utf-8"))
            .findall("{http://www.w3.org/2000/svg}text")
            if element.get("fill") == preview.GREEN and element.get("text-anchor") == "middle"]


class DeviceLayoutPreviewTest(unittest.TestCase):
    def test_checked_in_android_copy_reaches_phone_previews(self):
        for name, scene in (
            ("portrait", preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False)),
            ("landscape", preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True)),
            ("cover", preview.cover_scene()),
        ):
            with self.subTest(scene=name):
                labels = {op.args[2] for op in scene.operations if op.kind == "text"}
                self.assertLessEqual({"Phone", "USB-C", "Connected"}, labels)
                if name != "cover":
                    self.assertLessEqual({"PHONE", "COMPUTER"}, labels)

    def test_device_band_copy_tracks_android_resources(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strings.xml"
            strings = ET.parse(preview.STRINGS_XML)
            strings.find("string[@name='device_phone_name']").text = "Galaxy"
            strings.find("string[@name='device_link_connected']").text = r"Cable\nLinked"
            strings.find("string[@name='device_phone_kicker']").text = "HANDSET"
            strings.find("string[@name='device_computer_kicker']").text = "HOST"
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                scenes = (
                    ("portrait", preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False)),
                    ("landscape", preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True)),
                    ("cover", preview.cover_scene()),
                )
                mac = preview.tk_scene()
        for name, scene in scenes:
            with self.subTest(scene=name):
                labels = {op.args[2] for op in scene.operations if op.kind == "text"}
                self.assertLessEqual({"Galaxy", "Cable", "Linked"}, labels)
                self.assertFalse({"Phone", "USB-C", "Connected"} & labels)
                phone_x = next(op.args[0] for op in scene.operations
                               if op.kind == "text" and op.args[2] == "Galaxy")
                machine_x = next(op.args[0] for op in scene.operations
                                 if op.kind == "text" and op.args[2] == "MacBook")
                self.assertLess(phone_x, machine_x)
                if name != "cover":
                    self.assertLessEqual({"HANDSET", "HOST"}, labels)
        self.assertEqual(preview.tk_scene().svg(), mac.svg())

    def test_single_line_connected_copy_is_centred_in_the_band(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strings.xml"
            strings = ET.parse(preview.STRINGS_XML)
            strings.find("string[@name='device_link_connected']").text = "USB-C connected"
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                scenes = (preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False),
                          preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True),
                          preview.cover_scene())
        for scene in scenes:
            with self.subTest(scene=scene.width):
                links = [op.args for op in scene.operations
                         if op.kind == "text" and op.args[2] == "USB-C connected"]
                self.assertEqual(1, len(links))
                self.assertNotIn("", [op.args[2] for op in scene.operations
                                      if op.kind == "text"])
                _, y, _, size, *_ = links[0]
                band = rect_before_heading(scene, "Phone")
                self.assertAlmostEqual(band[1] + band[3] / 2, y + size / 2, delta=size / 4)

    def test_unsupported_connected_copy_reports_layout_limit(self):
        for copy in (r"USB-C\nConnected\nNow", r"\nConnected", r"USB-C\n\t"):
            with self.subTest(copy=copy), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "strings.xml"
                strings = ET.parse(preview.STRINGS_XML)
                strings.find("string[@name='device_link_connected']").text = copy
                strings.write(path, encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    with self.assertRaisesRegex(
                            RuntimeError, "device_link_connected must have one or two lines"):
                        preview.cover_scene()

    def test_phone_name_decodes_android_escape_and_nested_text(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strings.xml"
            strings = ET.parse(preview.STRINGS_XML)
            phone = strings.find("string[@name='device_phone_name']")
            phone.text = r'''"Galaxy\'s \"'''
            model = ET.SubElement(phone, "{urn:oasis:names:tc:xliff:document:1.2}g")
            model.text = "Flip"
            model.tail = r'''\" \u0036 \\"'''
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                labels = {op.args[2] for op in preview.cover_scene().operations
                          if op.kind == "text"}
            self.assertIn('Galaxy\'s "Flip" 6 \\', labels)

    def test_styled_and_untranslatable_text_preserve_android_boundaries(self):
        for source, expected in (
            ("<string><b>A</b> </string>", "A "),
            ("<string> A <b> B </b> C </string>", " A  B  C "),
            ('<string xmlns:x="urn:oasis:names:tc:xliff:document:1.2"> '
             '<x:g> A</x:g></string>', " A"),
            ('<string xmlns:x="urn:oasis:names:tc:xliff:document:1.2">'
             'A\\<x:g>n</x:g></string>', "An"),
            ('<string xmlns:x="urn:oasis:names:tc:xliff:document:1.2">'
             'A\\u00ab<x:g>1</x:g></string>', "A«1"),
        ):
            with self.subTest(source=source):
                self.assertEqual(expected, preview.decode_android_element(ET.fromstring(source), name="label"))
        nested = ('<string xmlns:x="urn:oasis:names:tc:xliff:document:1.2">'
                  '<x:g><b><x:g>Phone</x:g></b></x:g></string>')
        with self.assertRaisesRegex(RuntimeError, "nested XLIFF"):
            preview.decode_android_element(ET.fromstring(nested), name="label")

    def test_connected_copy_resolves_local_string_references(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strings.xml"
            strings = ET.parse(preview.STRINGS_XML)
            strings.find("string[@name='device_phone_name']").text = "@string/alias"
            ET.SubElement(strings.getroot(), "string", name="alias").text = "@string/device_alias"
            aliases = ET.ElementTree(ET.Element("resources"))
            ET.SubElement(aliases.getroot(), "string", name="device_alias", product="other").text = "Variant"
            ET.SubElement(aliases.getroot(), "item", name="device_alias", type="string",
                          product="default").text = "Pocket phone"
            aliases.write(Path(directory) / "aliases.xml", encoding="utf-8")
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                self.assertEqual("Pocket phone", preview.connected_device_labels().phone_name)
            aliases.find("item[@name='device_alias']").text = "@string/alias"
            aliases.write(Path(directory) / "aliases.xml", encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                with self.assertRaisesRegex(RuntimeError, "circular string reference"):
                    preview.connected_device_labels()
            strings.find("string[@name='device_phone_name']").text = "@null"
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                with self.assertRaisesRegex(RuntimeError, "unsupported resource reference"):
                    preview.connected_device_labels()
            for literal in ("@hello", "@ home", "@hello/world", "@+string/x", "?", "?foo/bar",
                            "?string/x", "?attr/", "?pkg:", "?:x", "@:string/target", "@string./x",
                            r"\@string/alias", '"@string/alias"'):
                strings.find("string[@name='device_phone_name']").text = literal
                strings.write(path, encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    self.assertEqual(literal.replace("\\@", "@").strip('"'),
                                     preview.connected_device_labels().phone_name)
            for invalid in ("@string/foo-bar", "@string/1abc", "@string/a b", "@string/a\nb",
                            "@configVarying/x", "@^attr-private/x", "?1abc", "?a b",
                            "?attr/a/b", "?a:b:c", "?attr/x:y", "?a::", "?a:b:", "@string.foo/x"):
                strings.find("string[@name='device_phone_name']").text = invalid
                strings.write(path, encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    with self.assertRaisesRegex(RuntimeError, "unsupported resource reference"):
                        preview.connected_device_labels()
            phone = strings.find("string[@name='device_phone_name']")
            phone.text = None
            outer = ET.SubElement(phone, "{urn:oasis:names:tc:xliff:document:1.2}g")
            ET.SubElement(outer, "{urn:oasis:names:tc:xliff:document:1.2}g").text = "@string/alias"
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                with self.assertRaisesRegex(RuntimeError, "device_phone_name has nested XLIFF"):
                    preview.connected_device_labels()

    def test_connected_copy_decodes_android_whitespace_and_escapes(self):
        for copy, expected in (
            (r'"USB-C \\n\nLinked"', [r"USB-C \n", "Linked"]),
            (r"USB-C\u000aLinked", ["USB-C", "Linked"]),
            ("USB-C&#10;Linked", ["USB-C Linked"]),
            ("USB-C&#xA;Linked", ["USB-C Linked"]),
            ("USB-C&#13;Linked", ["USB-C Linked"]),
            ('"USB-C&#10;Linked"', ["USB-C", "Linked"]),
            ('"USB-C  ready\nLinked"', ["USB-C  ready", "Linked"]),
            ("  USB-C  \n\t Linked  ", ["USB-C Linked"]),
            (r"USB-C\x20Linked", ["USB-Cx20Linked"]),
            (r"USB-C\123Linked", ["USB-C123Linked"]),
            ("USB-C\\", ["USB-C"]),
            ("USB-C\\ ", ["USB-C"]),
            ("USB-C \\ ", ["USB-C "]),
            ("USB-C\\ " + "\\", ["USB-C "]),
            (r"USB-C\u00ab", ["USB-C«"]),
            ('USB-C ""', ["USB-C "]),
            ('"" USB-C', [" USB-C"]),
            (r"USB-C \uD83D\uDE00", ["USB-C "]),
            ("USB-C 😀", ["USB-C 😀"]),
            ("USB-C &#x1F600;", ["USB-C 😀"]),
            ('  "" USB-C Linked  ', [" USB-C Linked"]),
            ('USB-C "" Linked', ["USB-C  Linked"]),
            ('"" USB-C Linked', [" USB-C Linked"]),
            ('USB-C Linked ""', ["USB-C Linked "]),
        ):
            with self.subTest(copy=copy), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "strings.xml"
                source = preview.STRINGS_XML.read_text(encoding="utf-8")
                path.write_text(source.replace(
                    r"USB-C\nConnected", copy), encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    self.assertEqual(expected, connected_svg_labels(preview.cover_scene()))

    def test_invalid_device_label_escapes_report_the_resource_name(self):
        for copy, error in (
            (r"USB-C\u12g", "has a malformed Unicode escape"),
            (r"USB-C\u", "has a malformed Unicode escape"),
            ("Don't", "has an unescaped apostrophe"),
            (r"USB-C\u12", "has a malformed Unicode escape"),
            (r"USB-C\uAB", "has a malformed Unicode escape"),
            (r"USB-C\u000c", "contains a character that SVG cannot represent"),
        ):
            with self.subTest(copy=copy), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "strings.xml"
                source = preview.STRINGS_XML.read_text(encoding="utf-8")
                path.write_text(source.replace(r"USB-C\nConnected", copy), encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    with self.assertRaisesRegex(RuntimeError, f"device_link_connected {error}"):
                        preview.cover_scene().svg()

    def test_blank_device_labels_report_the_resource_name(self):
        for name, copy in (
            ("device_phone_name", r'" \t "'),
            ("device_phone_kicker", r'" \t "'),
            ("device_computer_kicker", r'" \t "'),
            ("device_link_connected", ""),
            ("device_link_connected", r"\n\n"),
        ):
            with self.subTest(name=name, copy=copy), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "strings.xml"
                strings = ET.parse(preview.STRINGS_XML)
                strings.find(f"string[@name='{name}']").text = copy
                strings.write(path, encoding="utf-8")
                with patch.object(preview, "STRINGS_XML", path):
                    with self.assertRaisesRegex(RuntimeError, f"{name} must not be blank"):
                        preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False)

    def test_missing_device_label_reports_the_resource_name(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strings.xml"
            strings = ET.parse(preview.STRINGS_XML)
            strings.getroot().remove(strings.find("string[@name='device_phone_name']"))
            strings.write(path, encoding="utf-8")
            with patch.object(preview, "STRINGS_XML", path):
                with self.assertRaisesRegex(RuntimeError, "device_phone_name is missing from default values"):
                    preview.cover_scene()

    def test_preview_uses_only_black_white_and_working_green(self):
        for scene in (preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False),
                      preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True),
                      preview.cover_scene(), preview.tk_scene()):
            with self.subTest(scene=scene.width):
                colors = {element.attrib[attr]
                          for element in ET.fromstring(scene.svg()).iter()
                          for attr in ("fill", "stroke") if attr in element.attrib}
                self.assertLessEqual(colors, {preview.BLACK, preview.WHITE,
                                              preview.GREEN, "#008000"})

    def test_article_without_sample_uses_short_answer(self):
        scene = preview.Scene(400, 300)
        bottom = preview.article(scene, 10, 10, 380, scale=1, name="Example",
                                 maker="Local", where="PHONE", paragraphs=1)
        self.assertGreater(bottom, 10)
        self.assertIn(preview.SHORT_ANSWER, scene.svg())

    def test_column_math_reads_android_policy(self):
        threshold = preview.column_threshold()
        lane_count = len(preview.PREVIEW_CARDS)
        short_px, long_px = preview.INNER_SIZE_PX
        self.assertEqual(1, preview.column_count(threshold - 1, cover=False, lane_count=lane_count))
        self.assertEqual(2, preview.column_count(threshold, cover=False, lane_count=lane_count))
        self.assertEqual(1, preview.column_count(threshold, cover=False, lane_count=1))
        self.assertEqual(1, preview.column_count(threshold, cover=True, lane_count=lane_count))
        self.assertEqual(1, preview.column_count(
            short_px / preview.INNER_PX_PER_DP, cover=False, lane_count=lane_count))
        self.assertEqual(2, preview.column_count(
            long_px / preview.INNER_PX_PER_DP, cover=False, lane_count=lane_count))
        self.assertEqual((1.1, 0.9, 1.4), preview.band_weights())

    def test_inner_masthead_uses_420_dpi(self):
        for width, height in (preview.INNER_SIZE_PX, preview.INNER_SIZE_PX[::-1]):
            with self.subTest(width=width, height=height):
                scene = preview.inner_scene(width, height, landscape=width > height)
                masthead_x = next(op.args[0] for op in scene.operations
                                  if op.kind == "text" and op.args[2] == "GPU LINK")
                self.assertEqual(12 * (420 / 160), masthead_x)

    def test_phone_is_left_and_machine_is_right(self):
        phone_label = preview.connected_device_labels().phone_name
        for scene in (preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False),
                      preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True)):
            texts = [op.args for op in scene.operations if op.kind == "text"]
            phone_x, band_y, *_ = next(args for args in texts if args[2] == phone_label)
            machine_x = next(args[0] for args in texts if args[2] == "MacBook")
            self.assertLess(phone_x, machine_x)
            question_y = next(args[1] for args in texts if args[2] == "YOUR QUESTION")
            self.assertLess(band_y, question_y)
            self.assertIn("MOCK PREVIEW", scene.svg())
            if scene.width > scene.height:
                self.assertIn("Scroll for more answers", scene.svg())
            else:
                self.assertNotIn("Scroll for more answers", scene.svg())
        for scene, phone, machine in (
            (preview.cover_scene(), phone_label, "MacBook"),
            (preview.tk_scene(), "Phone", "MacBook"),
        ):
            texts = [op.args for op in scene.operations if op.kind == "text"]
            phone_x = next(args[0] for args in texts if args[2] == phone)
            machine_x = next(args[0] for args in texts if args[2] == machine)
            self.assertLess(phone_x, machine_x)
            self.assertIn("MOCK PREVIEW", scene.svg())

    def test_cool_heat_uses_android_copy_on_its_own_row(self):
        self.assertEqual("● Phone cool", preview.cool_heat_label(compact=False))
        self.assertEqual("● cool", preview.cool_heat_label(compact=True))
        for scene, label in (
            (preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False), "● Phone cool"),
            (preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True), "● Phone cool"),
            (preview.cover_scene(), "● cool"),
        ):
            texts = [op.args for op in scene.operations if op.kind == "text"]
            title = next(args for args in texts if args[2] == "GPU LINK")
            heat = next(args for args in texts if args[2] == label)
            self.assertEqual(preview.WHITE, heat[4])
            self.assertEqual("end", heat[6])
            self.assertGreaterEqual(heat[1], title[1] + title[3])
            heat_index = next(i for i, op in enumerate(scene.operations)
                              if op.kind == "text" and op.args[2] == label)
            next_box = next(op.args for op in scene.operations[heat_index + 1:]
                            if op.kind == "rect")
            self.assertLessEqual(heat[1] + heat[3], next_box[1])

    def test_landscape_card_columns_match_android_device_sides(self):
        source = preview.POLICY.read_text(encoding="utf-8")
        self.assertIn("if (side == Side.UNKNOWN)", source)
        self.assertNotIn("side == Side.PHONE && phoneCards > computerCards", source)
        self.assertEqual({
            "AceInstruct 1.5B": "left",
            "Nemotron Mini 4B": "left",
            "Qwen3.5-2B": "left",
            "Nemotron 3.5 Bolt": "right",
            "Granite 4.1 3B": "left",
            "LFM2 1.2B (baseline)": "left",
        }, preview.place_preview_lanes())
        scene = preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True)
        headings = {op.args[2]: op.args[0] for op in scene.operations
                    if op.kind == "text" and op.args[2] in preview.place_preview_lanes()}
        self.assertEqual(headings["AceInstruct 1.5B"], headings["Nemotron Mini 4B"])
        self.assertEqual(headings["Nemotron Mini 4B"], headings["Qwen3.5-2B"])
        self.assertEqual(headings["Qwen3.5-2B"], headings["Granite 4.1 3B"])
        self.assertEqual(headings["Qwen3.5-2B"], headings["LFM2 1.2B (baseline)"])
        self.assertLess(headings["Qwen3.5-2B"], headings["Nemotron 3.5 Bolt"])
        self.assertIn("PHONE · m3 · BASELINE", scene.svg())

    def test_landscape_scroll_cue_clears_second_phone_byline(self):
        scene = preview.inner_scene(*reversed(preview.INNER_SIZE_PX), landscape=True)
        card_x, card_y, card_width, card_height, *_ = rect_before_heading(scene, "Nemotron Mini 4B")
        _, y, _, size, *_ = next(
            op.args for op in scene.operations
            if op.kind == "text" and op.args[2] == "NVIDIA"
            and card_x < op.args[0] < card_x + card_width
            and card_y < op.args[1] < card_y + card_height
        )
        cue = rect_before_heading(scene, "Scroll for more answers")
        self.assertLess(y + size, cue[1])

    def test_mac_mock_uses_final_window_copy(self):
        scene = preview.tk_scene().svg()
        self.assertIn("Try again", scene)
        self.assertIn("Ready for questions on the phone.", scene)
        self.assertNotIn("Retry connection", scene)
        self.assertNotIn("Retry after phone recovery", scene)
        self.assertNotIn("THIS COMPUTER", scene)

    def test_portrait_matches_lineup_order_without_false_scroll_prompt(self):
        scene = preview.inner_scene(*preview.INNER_SIZE_PX, landscape=False)
        headings = {op.args[2]: op.args[1] for op in scene.operations
                    if op.kind == "text" and op.args[2] in preview.place_preview_lanes()}
        order = ["AceInstruct 1.5B", "Nemotron 3.5 Bolt", "Nemotron Mini 4B", "Qwen3.5-2B",
                 "LFM2 1.2B (baseline)", "Granite 4.1 3B"]
        for first, second in zip(order, order[1:], strict=False):
            self.assertLess(headings[first], headings[second])
        self.assertEqual(len(headings), 6)
        self.assertNotIn("Scroll for more answers", scene.svg())
        last_card = rect_before_heading(scene, order[-1])
        self.assertLessEqual(last_card[1] + last_card[3], scene.height)

    def test_cover_mock_stacks_answer_notes_and_summary(self):
        scene = preview.cover_scene()
        text = [op.args for op in scene.operations if op.kind == "text"]
        labels = {args[2]: args for args in text}
        summary_copy = "Ask the models to compare their answers."
        for label in ("Ask the models…", "Send", "NOTES", "SUMMARY", summary_copy):
            self.assertIn(label, labels)
        answer = rect_before_heading(scene, "Nemotron 3.5 Bolt")
        summary = rect_before_heading(scene, "SUMMARY")
        self.assertEqual(576, summary[1])
        notes_top = 480
        self.assertTrue(any(op.kind == "line" and op.args[1] == op.args[3] == notes_top
                            for op in scene.operations))
        self.assertLessEqual(answer[1] + answer[3], notes_top)
        self.assertGreaterEqual(labels["NOTES"][1], notes_top)
        self.assertLessEqual(labels["NOTES"][1] + labels["NOTES"][3], summary[1])
        self.assertLess(summary[1] + summary[3], scene.height)
        _, copy_y, _, copy_size, *_ = labels[summary_copy]
        self.assertGreaterEqual(copy_y, labels["SUMMARY"][1] + labels["SUMMARY"][3])
        self.assertLessEqual(copy_y + copy_size, summary[1] + summary[3])
        for op in scene.operations:
            if op.kind in {"rect", "text"}:
                with self.subTest(operation=op):
                    self.assertGreaterEqual(op.args[1], 0)
                    self.assertLessEqual(op.args[1] + op.args[3], scene.height)

    def test_standard_library_fallback_writes_valid_png(self):
        scene = preview.cover_scene()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "mock-cover.png"
            preview._stdlib_png(scene, path)
            data = path.read_bytes()
        self.assertTrue(data.startswith(b"\x89PNG\r\n\x1a\n"))
        self.assertEqual((748, 720), struct.unpack(">II", data[16:24]))

    def test_four_preview_files_have_expected_dimensions(self):
        with tempfile.TemporaryDirectory() as directory:
            outputs = preview.generate(Path(directory))
            self.assertEqual(4, len(outputs))
            dimensions = {
                path.name: struct.unpack(">II", path.read_bytes()[16:24])
                for path, _ in outputs
            }
        self.assertEqual({
            "mock-inner-portrait.png": (1080, 2640),
            "mock-inner-landscape.png": (2640, 1080),
            "mock-cover.png": (748, 720),
            "mock-mac-companion.png": (1100, 720),
        }, dimensions)


if __name__ == "__main__":
    unittest.main()
