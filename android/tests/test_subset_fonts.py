"""The regenerate command must leave bundled-unmodified fonts untouched."""

import importlib.util
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch

ANDROID = Path(__file__).resolve().parents[1]
SCRIPT = ANDROID / "scripts" / "subset-fonts.py"


def load_subset_fonts():
    # main() decides which files reach subset_font. Stub the subsetter so this
    # can run where fontTools is not installed, then call the real main().
    names = (
        "fontTools",
        "fontTools.subset",
        "fontTools.ttLib",
        "fontTools.ttLib.tables",
        "fontTools.ttLib.tables._g_l_y_f",
        "fontTools.ttLib.tables.ttProgram",
    )
    modules = {}
    for name in names:
        module = types.ModuleType(name)
        module.__path__ = []
        module.__package__ = name.rpartition(".")[0]
        modules[name] = module
        parent, dot, child = name.rpartition(".")
        if dot:
            setattr(modules[parent], child, module)
    modules["fontTools.ttLib"].TTFont = object
    modules["fontTools.ttLib.tables._g_l_y_f"].Glyph = object
    modules["fontTools.ttLib.tables._g_l_y_f"].GlyphCoordinates = object
    modules["fontTools.ttLib.tables.ttProgram"].Program = object
    saved = {name: sys.modules.get(name) for name in modules}
    sys.modules.update(modules)
    spec = importlib.util.spec_from_file_location("subset_fonts", SCRIPT)
    if spec is None or spec.loader is None:
        raise AssertionError("subset-fonts.py did not load")
    loaded = importlib.util.module_from_spec(spec)
    try:
        spec.loader.exec_module(loaded)
    finally:
        for name, previous in saved.items():
            if previous is None:
                sys.modules.pop(name, None)
            else:
                sys.modules[name] = previous
    modules["fontTools"].__version__ = loaded.FONTTOOLS_VERSION
    return loaded


class SubsetFontsTest(unittest.TestCase):
    def test_liberation_mono_bold_is_not_subset(self):
        bold = ANDROID / "app/src/main/res/font/liberation_mono_bold.ttf"
        self.assertTrue(bold.is_file())
        module = load_subset_fonts()
        with patch.object(module, "subset_font") as subset_font, patch.object(
                sys, "argv", ["subset-fonts.py"]):
            module.main()
        processed = [call.args[0].name for call in subset_font.call_args_list]
        self.assertNotIn("liberation_mono_bold.ttf", processed)
        # A font that is supposed to be subset must still be handed to subset_font,
        # so a loop that never runs cannot pass.
        self.assertIn("inter_regular.ttf", processed)


if __name__ == "__main__":
    unittest.main()
