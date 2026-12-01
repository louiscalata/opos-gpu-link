import subprocess
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("demo-deploy.sh")


class DemoDeployDryRunTests(unittest.TestCase):
    def test_dry_run_orders_steps_and_never_erases_app_data(self):
        result = subprocess.run(
            ["bash", str(SCRIPT), "--dry-run", "main", "m5-tb", "SERIAL", "/sdk/adb", "/models/bolt.gguf"],
            check=True,
            capture_output=True,
            text=True,
        )
        output = result.stdout
        expected = [
            "1. git archive --format=tar",
            "2. ./android/scripts/build-debug-apk.sh",
            "3. /sdk/adb -s SERIAL exec-out run-as os.opos.launcher tar",
            "4. /sdk/adb -s SERIAL install -r",
            '5. "$python" gpu_link_login_agent.py --python "$python" --port "$port" --serial "$agent_serial" --adb "$agent_adb" --model-path "$agent_model" --log-dir "$agent_log_dir" install',
            "6. wait for Ready for questions on the phone",
            "build and verify APK with host debug keystore",
            "back up app data before install",
            "install APK with adb install -r",
            "install login agent",
            "wait for companion readiness",
        ]
        positions = [output.index(item) for item in expected]
        self.assertEqual(positions, sorted(positions))
        self.assertNotRegex(output, r"(?i)\buninstall\b|\bclear\s+data\b")
        self.assertIn("DRY RUN", output)
        self.assertIn("git archive --format=tar main | ssh m5-tb", output)
        self.assertIn('mkdir -p \\"$tree\\" && tar -xf - -C \\"$tree\\"', output)
        self.assertIn("--python \"$python\" --port \"$port\" --serial \"$agent_serial\" --adb \"$agent_adb\" --model-path \"$agent_model\" --log-dir \"$agent_log_dir\" install", output)


if __name__ == "__main__":
    unittest.main()
