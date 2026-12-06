# Contributing

Open an issue for a reproducible bug, a setup problem, or a documentation correction. Small pull requests for docs, tests, and bug fixes are welcome.

## Before you start

- Read the [quick start](README.md#quick-start). If you use a coding agent, see [AGENTS.md](AGENTS.md).
- Include the commit or build, the phone model and Android version, and the shortest steps that reproduce the problem.
- Remove credentials, pairing codes, device identifiers, host details, local paths, and personal data from public reports and attachments. Use design mocks or redacted screenshots.
- See the [security policy](SECURITY.md) for vulnerability reporting.

## Tests

[GitHub Actions](.github/workflows/ci.yml) runs the public suites, Ruff, and the debug APK build. CI uses Python 3.12. The companion needs Python 3.10 or later, and the phone service and tools need 3.11 or later. The public phone-service suite runs independently of the separate OPOS host app.

From the checkout root:

```sh
python3 -B -m unittest discover -s companion -p 'test_*.py' -v
python3 -B -m unittest discover -s tools -p 'test_*.py' -v
```

```sh
cd phone-service
PYTHONPATH=src python3 -B -m unittest tests.test_ai_answers_ended tests.test_ai_answers_sentences tests.test_ai_page_answered_model tests.test_ai_request_identity tests.test_ai_page_web_status tests.test_ai_stream_budget tests.test_app_control tests.test_computer_words tests.test_decode_gate_stop tests.test_gpu_link_display_label tests.test_gpu_link_fallback_name tests.test_gpu_link_label_reconfirm tests.test_gpu_link_label_rename tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_link_api tests.test_run_link tests.test_sec01_e2e -v
```

```sh
# Ruff lint, as CI runs it (ruff 0.17.4)
python3 -m pip install ruff==0.17.4
ruff check --output-format github .
```

```sh
# Needs JDK 17 and JAVA_HOME. Compiles a subset of the app sources; no Android SDK or device.
android/scripts/run-host-tests.sh
```

## Build the APK

Set `JAVA_HOME` to JDK 17 and `ANDROID_SDK_ROOT` to an Android SDK with platform `android-37.0` and build-tools `37.0.0`.

If you have no debug keystore, create one using the key generation command in the [Android build job](.github/workflows/ci.yml). Use the debug keystore path expected by the build script, or set `DEBUG_KEYSTORE` to the key you created. Preserve any existing key.

Build the APK on your computer. From the checkout root, run:

```sh
android/scripts/build-debug-apk.sh
```

Before installing it, connect the phone with a USB-C data cable, enable USB debugging, and approve the computer on the phone.

```sh
adb install android/app/build/outputs/apk/debug/app-debug.apk
```

The APK requires Android 10 or later. Continue with the [phone service and companion setup](README.md#quick-start).

### Build the Play bundle

Set `JAVA_HOME` and `ANDROID_SDK_ROOT` as above, `BUNDLETOOL` to the bundletool-all.jar path, and `PLAY_VERSION_CODE` and `PLAY_VERSION_NAME` to the release version. Run `android/scripts/build-play-bundle.sh` for the release bundle. The script compiles a copy of the Java sources with `AppFlavor.PLAY` set to true (`tools/play_sources.py`), so the bundle saves answers in encrypted storage on the phone instead of talking to the phone service. The script stops if the shrunk app still contains the sideload client. It uses R8 to shrink and optimize the app, writes `android/app/build/outputs/bundle/playRelease/app-play-release.aab`, and keeps `android/app/build/outputs/bundle/playRelease/mapping.txt` for upload to Play. CI uses scripts rather than Gradle, and no Gradle `bundleRelease` task is part of the supported build workflow. This script is the release bundle target.

For a signed bundle, set `PLAY_UPLOAD_KEYSTORE` to the upload keystore path. The script reads its store password from the macOS login keychain item with service `os.opos.launcher.play-upload` and account `upload-keystore`, and signs with alias `upload`. If the key password differs, `jarsigner` prompts for it. If the keystore variable is unset, or if you pass `--unsigned`, the script builds an unsigned bundle.

## Pull requests

Use the [pull request template](.github/pull_request_template.md) and link any relevant issue. Include the checks you ran and their results.

- One change per pull request.
- Do not change app or companion behavior in a docs-only change.
- For a UI change, include redacted before and after images and report TalkBack and 1.5× font-scale checks. List any outstanding device checks.
- Wait for green CI and use a merge commit. No force-push or admin bypass.
