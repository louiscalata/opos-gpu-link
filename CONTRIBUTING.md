# Contributing

Thank you for looking. OPOS GPU Link is an early public demo. Issues are welcome. Pull requests that fix docs, tests, or a clear bug are welcome too; please keep them small.

## Before you start

- Read [README.md](README.md) and, for running from source, [companion/SETUP.md](companion/SETUP.md).
- USB is the only link today. Wireless: coming later.
- Do not paste API keys, pairing codes, model-server keys, or private host-app code into issues or pull requests. Security reports go to [SECURITY.md](SECURITY.md).

## Tests

GitHub Actions on `ubuntu-latest` runs the public suites, a Ruff lint job and the debug APK build (no secrets, no self-hosted runners). CI uses Python 3.12; the companion needs Python 3.10 or later, and the phone service and tools need 3.11 or later. Tests that need the private host app stay excluded, as [phone-service/README.md](phone-service/README.md) says.

From the checkout root:

```sh
python3 -B -m unittest discover -s companion -p 'test_*.py' -v
python3 -B -m unittest discover -s tools -p 'test_*.py' -v
```

```sh
cd phone-service
PYTHONPATH=src python3 -B -m unittest tests.test_ai_answers_ended tests.test_ai_answers_sentences tests.test_ai_page_web_status tests.test_ai_stream_budget tests.test_app_control tests.test_computer_words tests.test_decode_gate_stop tests.test_gpu_link_display_label tests.test_gpu_link_fallback_name tests.test_gpu_link_label_reconfirm tests.test_gpu_link_label_rename tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_link_api tests.test_run_link tests.test_sec01_e2e -v
```

```sh
# Ruff lint, as CI runs it (ruff 0.17.4)
python3 -m pip install ruff==0.17.4
ruff check .
```

```sh
# Needs JDK 17 and JAVA_HOME. Compiles a subset of the app sources; no Android SDK or device.
cd android
./scripts/run-host-tests.sh
```

## Build the APK

This script needs JDK 17 and an Android SDK with platform `android-37.0` and build-tools `37.0.0`. It also expects a debug keystore at `~/.android/debug.keystore`, or at the path set by `DEBUG_KEYSTORE`. From the checkout root, replace the paths with your installed JDK and SDK:

```sh
JAVA_HOME=/path/to/jdk17 ANDROID_SDK_ROOT=/path/to/sdk android/scripts/build-debug-apk.sh
```

Install the result from `android/app/build/outputs/apk/debug/app-debug.apk`. CI runs the same build with a throwaway keystore set through `DEBUG_KEYSTORE`.

## Pull requests

Use the pull request template: What? / Why? / How? / Testing / Screenshots / Anything else?

- One change per pull request.
- Do not change app or companion behavior in a docs-only change.
- Wait for CI to go green, then merge with a merge commit. No force-push, no admin bypass.
- Do not merge Dependabot version bumps before 10 Dec 2026. The current Action pins are the ones the demo CI is green on.
