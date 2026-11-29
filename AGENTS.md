# Agent instructions

These rules apply to every coding agent in this repository. `CLAUDE.md` and `GEMINI.md` point here. This file is project memory: when the same finding shows up in 2 or more reviews, add it under "Recurring review findings" in its own docs-only pull request.

## Work

- Explore first: read the files you will touch and `git log -5 --stat -- <file>` before editing.
- For a complex task, write a short plan (finding, file, change, test) before coding, and keep to it.
- Stay inside the task. One change per pull request; a docs-only change does not change app or companion behavior (`CONTRIBUTING.md`, "Pull requests").
- Use a separate git worktree for each task, with one writer per worktree.
- Cite specific files and lines in findings and PR bodies.
- Stop after 3 failures of the same step and report what failed.

## Build and test

Run the suites that cover your change until they pass. Then check logs and screenshots yourself. Tests check behavior, never source text.

Python, as `.github/workflows/ci.yml` runs them, from the checkout root:

```sh
python3 -m pip install --disable-pip-version-check ruff==0.17.4
ruff check --output-format github .
python3 -B -m unittest discover -s companion -p 'test_*.py' -v
python3 -B -m unittest discover -s tools -p 'test_*.py' -v
```

For the phone-service suite, run the command of the "Run phone-service public suite" step in `.github/workflows/ci.yml` from `phone-service`. That step holds the module list.

The Android host tests need JDK 17 in `JAVA_HOME`. The APK build also needs `ANDROID_SDK_ROOT` with platform `android-37.0` and build-tools `37.0.0`, and a debug keystore at `~/.android/debug.keystore` or at the path set by `DEBUG_KEYSTORE` (`CONTRIBUTING.md`, "Build the APK"). From the checkout root, replace the paths with your installed JDK and SDK:

```sh
JAVA_HOME=/path/to/jdk17 android/scripts/run-host-tests.sh
JAVA_HOME=/path/to/jdk17 ANDROID_SDK_ROOT=/path/to/sdk android/scripts/build-debug-apk.sh
```

`run-host-tests.sh` ends with `JAVA_CLASSES_PASSED=<count>`. The app's minSdk is 29 (`--min-sdk-version` in `android/scripts/build-debug-apk.sh`).

## Permissions

- Never push, merge or edit settings unless asked.
- Wait for CI to go green, then merge with a merge commit. No force-push, no admin bypass (`CONTRIBUTING.md`, "Pull requests").
- Never print, copy or commit secrets, `.env` files, keystores, tokens, or logs that contain them (`SECURITY.md`).

## Zero slop

- Make the smallest focused diff: no narrating comments, no dead code, no unrelated changes.
- No time-relative or demo-relative wording in UI, docs or identifiers: no "tonight", "today", "demo" or show names.
- User-facing copy says "computer" when it means any computer, and "Mac" only for a Mac. Never call a Mac a PC.
- UI is black and white on the H5, S5 and B5 type roles. Red only for errors, green only for success or live. Touch targets are at least 48dp. Text meets WCAG AA contrast.
- Screenshots must show the change.
- Never invent numbers. Report only results you ran.

## Pull request bodies

- Use exactly these sections: What?, Why?, How?, Testing, Screenshots, Anything else? (`.github/pull_request_template.md`).
- Write a title that says what the change does. Do not use "Restore" unless something is actually being restored.
- For a change with no UI, write "No visual change." under Screenshots.
- This repo is public: never mention sandboxes, orchestrators, agent tooling, or suite errors that are unrelated to the change.
- List device checks you could not run under "Anything else?" as plain checks for a person with the phone.

## Recurring review findings

- Test behavior, not source text. #183 (`fbc29a0`) replaced a `readString` and `contains` check on `MainActivity.java` with a behavioral test.
- Update state after every async event. Examples: the header stuck on Streaming after every lane was Done (#175), the window status stopping after an HTTP error (#229), stale e2e receipts (#230), and a lane left pending through a failed swap (#234).
- Remove time-relative words: TONIGHT became THIS RUN (#189), and `TonightRows` became `TimingRows` (#231).
- Say computer, not PC, and Mac only for a Mac (#57, #178).
- Keep red for errors and green for success or live: cool heat and the fastest line use ink (#154), the Mac GPU waiting line stays neutral (#169), and a planned cable pause shows no red (#64).
- Put user-facing Android copy in `strings.xml` (#124, #139, #212).
- Keep touch targets at 48dp or more (#73, #90, #142) and the type on H5, S5 and B5 (#89, #140).
- Keep Android code safe on API 29 (#147, #188).
