import os
import plistlib
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("demo-deploy.sh")


class DemoDeployDryRunTests(unittest.TestCase):
    def test_requires_ref_and_ssh_host_before_running_commands(self):
        with tempfile.TemporaryDirectory() as directory:
            trace = Path(directory) / "trace"
            for command in ("git", "ssh"):
                stub = Path(directory) / command
                stub.write_text('#!/bin/sh\nprintf "%s\\n" "$0" >> "$TRACE"\nexit 1\n')
                stub.chmod(0o755)
            env = {**os.environ, "PATH": f"{directory}:{os.environ['PATH']}", "TRACE": str(trace)}
            for options in ([], ["--dry-run"]):
                for positional in ([], ["main"]):
                    with self.subTest(options=options, positional=positional):
                        result = subprocess.run(
                            ["bash", str(SCRIPT), *options, *positional],
                            env=env, capture_output=True, text=True, timeout=10,
                        )
                        self.assertEqual(result.returncode, 2)
                        self.assertIn("Usage: tools/demo-deploy.sh", result.stderr)
                        self.assertIn("REF SSH_HOST [ADB_SERIAL [ADB_PATH [MODEL_PATH]]]", result.stderr)
                        self.assertEqual(result.stdout, "")
                        self.assertFalse(trace.exists())

    def test_dry_run_orders_steps_and_never_erases_app_data(self):
        result = subprocess.run(
            ["bash", str(SCRIPT), "--dry-run", "main", "demo-mac", "SERIAL", "/sdk/adb", "/models/bolt.gguf"],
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
        self.assertIn("git archive --format=tar main | ssh demo-mac", output)
        self.assertIn('mkdir -p \\"$tree\\" && tar -xf - -C \\"$tree\\"', output)
        self.assertIn("--python \"$python\" --port \"$port\" --serial \"$agent_serial\" --adb \"$agent_adb\" --model-path \"$agent_model\" --log-dir \"$agent_log_dir\" install", output)


@unittest.skipUnless(os.path.exists("/bin/zsh"),
                     "the host deploy script runs under zsh; /bin/zsh is not installed here")
class DemoDeployHostScriptTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="demo deploy ")
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.home = self.base / "host home"
        self.bin = self.base / "stub commands"
        self.home.mkdir()
        self.bin.mkdir()
        self.trace = self.base / "trace"
        self.old_tree = self.base / "previous deployment"
        (self.old_tree / "companion" / "runtime").mkdir(parents=True)
        (self.old_tree / "companion" / "runtime" / "fixture.dat").write_text("runtime")
        launch_agents = self.home / "Library" / "LaunchAgents"
        launch_agents.mkdir(parents=True)
        self.plist = launch_agents / "os.opos.gpulink.companion.plist"
        self.old_plist = {
            "WorkingDirectory": str(self.old_tree / "companion"),
            "ProgramArguments": [
                "/stub/python3", "--port", "38400", "--serial", "OLD-SERIAL",
                "--adb", "/old/adb", "--model-path", "/old/model.gguf",
                "--log-dir", "/old/logs", "--no-extras",
            ],
        }
        self.plist.write_bytes(plistlib.dumps(self.old_plist))
        self.new_plist_fixture = self.base / "new-agent.plist"
        self.new_plist_fixture.write_bytes(plistlib.dumps({
            "WorkingDirectory": "/new/deployment/companion",
            "ProgramArguments": ["/stub/python3", "--serial", "NEW-SERIAL"],
        }))
        self.jdk = self.base / "JDK 17"
        (self.jdk / "bin").mkdir(parents=True)
        self._write(self.jdk / "bin" / "java", '#!/bin/sh\necho \'java version "17.0.1"\' >&2\n')
        self.sdk = self.base / "Android SDK"
        signer = self.sdk / "build-tools" / "37.0.0" / "apksigner"
        signer.parent.mkdir(parents=True)
        self._write(signer, '#!/bin/sh\nprintf "apksigner %s\\n" "$*" >> "$TRACE"\n')
        self.real_python = os.path.realpath(os.environ.get("PYTHON", sys.executable))
        self._write(self.bin / "python3", self._python_stub())
        self._write(self.bin / "adb", '#!/bin/bash\nprintf "adb" >> "$TRACE"; printf " <%s>" "$@" >> "$TRACE"; printf "\\n" >> "$TRACE"\n')
        self._write(self.bin / "launchctl", '#!/bin/bash\nprintf "launchctl" >> "$TRACE"; printf " <%s>" "$@" >> "$TRACE"; printf "\\n" >> "$TRACE"\n')
        self._write(self.bin / "plutil", '#!/bin/bash\nprintf "plutil %s\\n" "$*" >> "$TRACE"; printf "%s\\n" "$PREVIOUS_TREE/companion"\n')
        self._write(self.bin / "sleep", '#!/bin/sh\nexit 0\n')
        self._write(self.bin / "ssh", self._ssh_stub())
        self._write(self.bin / "apksigner", '#!/bin/sh\nexit 0\n')
        (self.home / "Library" / "Logs" / "OPOS GPU Link").mkdir(parents=True)

    def _write(self, path, contents):
        path.write_text(contents)
        path.chmod(0o755)

    def _python_stub(self):
        return textwrap.dedent(f"""\
            #!/bin/bash
            if [[ ${{1:-}} == -c ]]; then exit 0; fi
            if [[ ${{1:-}} == */demo_smoke.py ]]; then
                printf 'smoke' >> "$TRACE"; printf ' <%s>' "$@" >> "$TRACE"; printf '\\n' >> "$TRACE"
                [[ $LOG_MODE == ready ]]
                exit $?
            fi
            if [[ ${{1:-}} == gpu_link_mlx_stage.py ]]; then printf 'stage\\n' >> "$TRACE"; fi
            if [[ ${{1:-}} == gpu_link_login_agent.py ]]; then
                printf 'agent' >> "$TRACE"; printf ' <%s>' "$@" >> "$TRACE"; printf '\\n' >> "$TRACE"
                "$REAL_PYTHON" - "$@" <<'PY'
            import os
            import pathlib
            import shutil
            import sys
            home = pathlib.Path(os.environ['HOME'])
            plist = home / 'Library/LaunchAgents/os.opos.gpulink.companion.plist'
            shutil.copyfile(os.environ['NEW_PLIST_FIXTURE'], plist)
            log = home / 'Library/Logs/OPOS GPU Link/companion.out.log'
            mode = os.environ['LOG_MODE']
            text = {{'ready': 'Ready for questions on the phone\\n',
                    'model': 'A model or tool is missing\\n',
                    'usb': 'USB tools are missing\\n',
                    'timeout': '',
                    'append-ready': 'Ready for questions on the phone\\n',
                    'append-timeout': '',
                    'install-fail': ''}}[mode]
            with log.open('a' if mode.startswith('append-') else 'w') as handle:
                handle.write(text)
            PY
                if [[ $LOG_MODE == install-fail ]]; then exit 1; fi
                "$BIN/launchctl" bootout gui/501/os.opos.gpulink.companion
                "$BIN/launchctl" bootstrap gui/501 "$HOME/Library/LaunchAgents/os.opos.gpulink.companion.plist"
                exit 0
            fi
            exec "{self.real_python}" "$@"
        """)

    def _ssh_stub(self):
        return textwrap.dedent("""\
            #!/bin/bash
            printf 'ssh' >> "$TRACE"; printf ' <%s>' "$@" >> "$TRACE"; printf '\\n' >> "$TRACE"
            command=${!#}
            export HOME="$REMOTE_HOME"
            if [[ $command == *'tar -xf - -C '* ]]; then
                tar() {
                    local tree=${!#}
                    mkdir -p "$tree/android/scripts" "$tree/companion"
                    cp "$STAGE_HELPER" "$tree/companion/gpu_link_mlx_stage.py"
                    cat > "$tree/android/scripts/build-debug-apk.sh" <<'BUILD'
            #!/bin/bash
            mkdir -p android/app/build/outputs/apk/debug
            : > android/app/build/outputs/apk/debug/app-debug.apk
            printf 'build\\n' >> "$TRACE"
            BUILD
                    chmod +x "$tree/android/scripts/build-debug-apk.sh"
                    cat >/dev/null
                }
                eval "$command"
                exit $?
            fi
            exec /bin/zsh -c "$command"
        """)

    def _run_deploy(self, mode, *options, model="/models/bolt model.gguf"):
        env = os.environ.copy()
        local_home = self.base / "local home"
        local_home.mkdir(exist_ok=True)
        env.update({
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "HOME": str(local_home),
            "REMOTE_HOME": str(self.home),
            "TRACE": str(self.trace),
            "BIN": str(self.bin),
            "REAL_PYTHON": self.real_python,
            "NEW_PLIST_FIXTURE": str(self.new_plist_fixture),
            "PREVIOUS_TREE": str(self.old_tree),
            "LOG_MODE": mode,
            "STAGE_HELPER": str(SCRIPT.parent.parent / "companion" / "gpu_link_mlx_stage.py"),
            "DEMO_SSH_CONFIG": str(self.base / "fleet ssh config"),
        })
        return subprocess.run(
            ["bash", str(SCRIPT), "--java-home", str(self.jdk), "--android-sdk", str(self.sdk),
             "--python", str(self.bin / "python3"), *options, "main", "demo-mac", "SERIAL-NEW",
             str(self.bin / "adb"), model],
            env=env, capture_output=True, text=True, timeout=30,
        )

    def test_runs_generated_zsh_with_empty_optional_args_and_preserves_runtime_and_agent_values(self):
        result = self._run_deploy("ready")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        trace = self.trace.read_text()
        self.assertEqual(trace.count("ssh <-F>"), 2)
        self.assertIn("<-F> <" + str(self.base / "fleet ssh config") + "> <demo-mac>", trace)
        self.assertIn("<SERIAL-NEW>", trace)
        self.assertIn("<" + str(self.bin / "adb") + ">", trace)
        self.assertIn("</models/bolt model.gguf>", trace)
        self.assertIn("<--serial> <SERIAL-NEW>", trace)
        self.assertIn("<--adb> <" + str(self.bin / "adb") + ">", trace)
        self.assertIn("<--model-path> </models/bolt model.gguf>", trace)
        self.assertIn("/models/bolt\\ model.gguf ''", trace)
        self.assertNotIn("SERIAL-NEW:-", trace)
        deployed_runtime = list((self.home / "Library/Application Support/OPOS GPU Link/deployments").glob("*/companion/runtime/fixture.dat"))
        self.assertEqual(len(deployed_runtime), 1)
        self.assertEqual(deployed_runtime[0].read_text(), "runtime")
        self.assertIn("deployment complete", result.stdout)

    def test_mlx_deployment_stages_local_runtime_and_passes_backend(self):
        source_venv = self.base / "source venv"
        mlx_python = source_venv / "bin" / "python"
        mlx_python.parent.mkdir(parents=True)
        self._write(mlx_python, "#!/bin/sh\nexit 0\n")
        (source_venv / "pyvenv.cfg").write_text("home = /usr/bin\n")
        mlx_model = self.base / "Bolt MLX"
        mlx_model.mkdir()
        (mlx_model / "config.json").write_text("{}\n")
        result = self._run_deploy("ready", "--backend", "mlx", "--mlx-python", str(mlx_python),
                                  "--mlx-model", str(mlx_model), model="")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        trace = self.trace.read_text()
        self.assertIn("<--backend> <mlx>", trace)
        self.assertNotIn("<--model-path>", trace)
        self.assertLess(trace.index("stage\n"), trace.index("<install> <-r>"))
        deployed = list((self.home / "Library/Application Support/OPOS GPU Link/deployments")
                        .glob("*/companion/runtime"))
        self.assertEqual(len(deployed), 1)
        self.assertTrue((deployed[0] / "mlx-venv/bin/python").is_file())
        self.assertEqual((deployed[0] / "mlx-models/Bolt MLX/config.json").read_text(), "{}\n")

    def test_deploy_rejects_multiple_agent_serials_before_apk_install(self):
        self.old_plist["ProgramArguments"] += ["--serial", "OTHER-USB"]
        self.plist.write_bytes(plistlib.dumps(self.old_plist))
        result = self._run_deploy("ready")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("multiple --serial", result.stderr)
        self.assertNotIn("<install> <-r>", self.trace.read_text())
        self.assertEqual(plistlib.loads(self.plist.read_bytes()), self.old_plist)

    def test_deploy_rejects_unpinned_llamacpp_extras_before_apk_install(self):
        self.old_plist["ProgramArguments"].remove("--no-extras")
        self.plist.write_bytes(plistlib.dumps(self.old_plist))
        result = self._run_deploy("ready")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("--no-extras", result.stderr)
        self.assertNotIn("extra-model", result.stderr)
        self.assertNotIn("<install> <-r>", self.trace.read_text())

    def test_archive_uses_target_home_when_caller_home_differs(self):
        result = self._run_deploy("ready")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertFalse((self.base / "local home" / "Library").exists())
        staged = list((self.home / "Library/Application Support/OPOS GPU Link/deployments")
                      .glob("*/companion/runtime/fixture.dat"))
        self.assertEqual(len(staged), 1)

    def test_stale_ready_and_answer_do_not_pass_deployment(self):
        logfile = self.home / "Library/Logs/OPOS GPU Link/companion.out.log"
        logfile.write_text("Ready for questions on the phone\nAnswer started\n")
        result = self._run_deploy("append-timeout")
        self.assertIn("readiness text not found", result.stderr)
        self.assertNotEqual(result.returncode, 0)

    def test_old_error_does_not_roll_back_a_ready_deployment(self):
        logfile = self.home / "Library/Logs/OPOS GPU Link/companion.out.log"
        logfile.write_text("USB tools are missing\n")
        result = self._run_deploy("append-ready")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("deployment complete", result.stdout)

    def test_smoke_requires_answer_after_question(self):
        logfile = self.home / "Library/Logs/OPOS GPU Link/companion.out.log"
        logfile.write_text("Answer started\n")
        result = self._run_deploy("append-ready", "--smoke-question", "test")
        self.assertIn("smoke question did not complete", result.stderr)
        self.assertIn("<--panes> <phone> <gpu> <--question=test>", self.trace.read_text())
        self.assertEqual(plistlib.loads(self.plist.read_bytes()), self.old_plist)
        self.assertNotEqual(result.returncode, 0)

    def test_readiness_timeout_reinstalls_previous_agent(self):
        result = self._run_deploy("timeout")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reinstalling the previous companion agent", result.stderr)
        self.assertIn("Previous companion agent reinstalled", result.stderr)
        self.assertEqual(plistlib.loads(self.plist.read_bytes()), self.old_plist)
        trace = self.trace.read_text()
        self.assertEqual(trace.count("launchctl <bootstrap>"), 2)
        self.assertIn("readiness text not found", result.stderr)

    def test_model_or_usb_errors_in_log_reinstall_previous_agent(self):
        for mode, expected in (("model", "missing model or tool"), ("usb", "missing USB tools")):
            with self.subTest(mode=mode):
                self.trace.unlink(missing_ok=True)
                self.plist.write_bytes(plistlib.dumps(self.old_plist))
                result = self._run_deploy(mode)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected, result.stderr)
                self.assertIn("Previous companion agent reinstalled", result.stderr)
                self.assertEqual(plistlib.loads(self.plist.read_bytes()), self.old_plist)

    def test_agent_install_failure_also_reinstalls_previous_agent(self):
        result = self._run_deploy("install-fail")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("login agent install failed", result.stderr)
        self.assertIn("Previous companion agent reinstalled", result.stderr)
        self.assertEqual(plistlib.loads(self.plist.read_bytes()), self.old_plist)


if __name__ == "__main__":
    unittest.main()
