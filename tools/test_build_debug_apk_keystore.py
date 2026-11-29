# SPDX-License-Identifier: Apache-2.0
"""The debug APK build signs with DEBUG_KEYSTORE, or with ~/.android/debug.keystore."""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ANDROID = Path(__file__).resolve().parents[1] / "android"
STUB = """#!/usr/bin/env python3
import os, sys, zipfile
from pathlib import Path
name, args = Path(sys.argv[0]).name, sys.argv[1:]
with open(os.environ["STUB_LOG"], "a") as log:
    log.write(" ".join([name, *args]) + "\\n")
after = lambda flag: Path(args[args.index(flag) + 1])
if name == "aapt2" and args[0] == "link":
    zipfile.ZipFile(after("-o"), "w").close()
elif name == "javac":
    (after("-d") / "Stub.class").touch()
elif name == "d8":
    (after("--output") / "classes.dex").touch()
elif name == "apksigner" and args[0] == "sign":
    after("--out").touch()
"""


class DebugKeystoreTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        project = self.root / "android"
        (project / "scripts").mkdir(parents=True)
        shutil.copy(ANDROID / "scripts/build-debug-apk.sh", project / "scripts")
        main = project / "app/src/main"
        (main / "res").mkdir(parents=True)
        (main / "java").mkdir()
        (main / "java/Stub.java").touch()
        shutil.copy(ANDROID / "app/src/main/AndroidManifest.xml", main)
        stub = self.root / "stub"
        stub.write_text(STUB)
        stub.chmod(0o755)
        tools = {"jdk/bin": ["javac"], "sdk/build-tools/37.0.0": ["aapt2", "d8", "zipalign", "apksigner"]}
        for folder, names in tools.items():
            (self.root / folder).mkdir(parents=True)
            for name in names:
                (self.root / folder / name).symlink_to(stub)
        self.script = project / "scripts/build-debug-apk.sh"

    def signing_keystore(self, **extra):
        log = self.root / "log"
        env = {
            "PATH": os.environ["PATH"],
            "HOME": str(self.root / "home"),
            "JAVA_HOME": str(self.root / "jdk"),
            "ANDROID_SDK_ROOT": str(self.root / "sdk"),
            "STUB_LOG": str(log),
            **extra,
        }
        subprocess.run(["bash", str(self.script)], env=env, check=True, capture_output=True)
        sign = next(line.split() for line in log.read_text().splitlines() if line.startswith("apksigner sign"))
        return sign[sign.index("--ks") + 1]

    def test_signs_with_the_default_debug_keystore(self):
        self.assertEqual(self.signing_keystore(), str(self.root / "home/.android/debug.keystore"))

    def test_signs_with_the_keystore_set_by_debug_keystore(self):
        self.assertEqual(self.signing_keystore(DEBUG_KEYSTORE="/elsewhere/ci.keystore"), "/elsewhere/ci.keystore")


if __name__ == "__main__":
    unittest.main()
