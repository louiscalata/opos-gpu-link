import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from play_sources import FLAVOR, copy_sources, play_flavor

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "android/app/src/main/java"
SCRIPT = ROOT / "android/scripts/build-play-bundle.sh"


class PlaySourcesTests(unittest.TestCase):
    def test_main_tree_is_the_sideload_flavor(self):
        self.assertIn("static final boolean PLAY = false;", (JAVA / FLAVOR).read_text(encoding="utf-8"))

    def test_copy_turns_only_the_flag_on(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / "java"
            copy_sources(JAVA, output)
            originals = sorted(path.relative_to(JAVA) for path in JAVA.rglob("*") if path.is_file())
            copies = sorted(path.relative_to(output) for path in output.rglob("*") if path.is_file())
            self.assertEqual(originals, copies)
            for name in originals:
                original = (JAVA / name).read_bytes()
                copied = (output / name).read_bytes()
                if name == FLAVOR:
                    self.assertEqual(copied, original.replace(b"PLAY = false;", b"PLAY = true;"))
                else:
                    self.assertEqual(copied, original, name)
            self.assertIn("static final boolean PLAY = false;", (JAVA / FLAVOR).read_text(encoding="utf-8"))

    def test_refuses_an_unexpected_flag(self):
        for source in (
            "final class AppFlavor {\n    static final boolean PLAY = true;\n}\n",
            "final class AppFlavor {\n    static boolean PLAY = false;\n}\n",
            "final class AppFlavor {\n    static final boolean PLAY = false;\n    static final boolean PLAY = false;\n}\n",
        ):
            with self.subTest(source=source), self.assertRaises(ValueError):
                play_flavor(source)

    def test_refuses_an_existing_output(self):
        with tempfile.TemporaryDirectory() as temp, self.assertRaises(FileExistsError):
            copy_sources(JAVA, temp)

    def test_command_line(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / "java"
            subprocess.run(
                [sys.executable, str(ROOT / "tools/play_sources.py"), str(JAVA), str(output)],
                check=True,
                capture_output=True,
            )
            self.assertIn("static final boolean PLAY = true;", (output / FLAVOR).read_text(encoding="utf-8"))

    def test_bundle_compiles_the_play_copy(self):
        script = SCRIPT.read_text(encoding="utf-8")
        self.assertIn('python3 ../tools/play_sources.py app/src/main/java "$WORK/java"', script)
        self.assertIn("find \"$WORK/java\" -name '*.java' -print0", script)
        self.assertNotIn("find app/src/main/java", script)


if __name__ == "__main__":
    unittest.main()
