# Agent instructions

These rules apply to every coding agent in this repository: Claude Opus, Mythos, Fable, Gemini Neon and Codex. `CLAUDE.md` and `GEMINI.md` point here. This file is project memory: when the same finding shows up in 2 or more reviews, add it under "Recurring review findings" in the next PR.

## Work

- Explore first: read the files you will touch and `git log -5 --stat -- <file>` before editing.
- For a complex task, write a short plan (finding, file, change, test) before coding, and keep to it.
- Stay inside the task. One change per pull request (`CONTRIBUTING.md:53`); a docs-only change does not change app or companion behavior (`CONTRIBUTING.md:54`).
- Use a separate git worktree for each task, with one writer per worktree.
- Cite specific files and lines in findings and PR bodies.
- Stop after 3 failures of the same step and report what failed.

## Build and test

Run the suites that cover your change until they pass. Then check logs and screenshots yourself. Tests check behavior, never source text.

Python, as `.github/workflows/ci.yml` runs them (lines 28-61), from the checkout root:

```sh
python -m pip install --disable-pip-version-check ruff==0.17.4
ruff check --output-format github .
python3 -B -m unittest discover -s companion -p 'test_*.py' -v
python3 -B -m unittest discover -s tools -p 'test_*.py' -v
cd phone-service
PYTHONPATH=src python3 -B -m unittest tests.test_ai_answers_ended tests.test_ai_answers_sentences tests.test_ai_page_web_status tests.test_ai_stream_budget tests.test_app_control tests.test_computer_words tests.test_decode_gate_stop tests.test_gpu_link_display_label tests.test_gpu_link_fallback_name tests.test_gpu_link_label_reconfirm tests.test_gpu_link_label_rename tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_link_api tests.test_run_link tests.test_sec01_e2e -v
```

Android needs JDK 17 in `JAVA_HOME`; the APK build also needs `ANDROID_SDK_ROOT` with platform `android-37.0` and build-tools `37.0.0` (`CONTRIBUTING.md:41`). Set both to your installed paths:

```sh
cd android
./scripts/run-host-tests.sh
./scripts/build-debug-apk.sh
```

`run-host-tests.sh` ends with `JAVA_CLASSES_PASSED=<count>`. The app's minSdk is 29 (`android/scripts/build-debug-apk.sh:35`).

## Permissions

- Never push, merge or edit settings unless asked.
- No force-push, no admin bypass, merge commits only (`CONTRIBUTING.md:55`).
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
- For a change with no UI, write "No visual change." under Screenshots.
- This repo is public: never mention sandboxes, orchestrators, agent tooling, or suite errors that are unrelated to the change.
- List device checks you could not run under "Anything else?" as plain checks for a person with the phone.

## Recurring review findings

- Test behavior, not source text. #183 (`fbc29a0`) replaced a `readString` and `contains` check on `MainActivity.java` with a behavioral test.
- Update state after every async event. Examples: the header stuck on Streaming after every lane was Done (#175), the window status stopping after an HTTP error (#229), stale e2e receipts (#230), and a lane left pending through a failed swap (#234).
- Remove time-relative words: TONIGHT became THIS RUN (#189), and `TonightRows` became `TimingRows` (#231).
- Say computer, not PC, and Mac only for a Mac (#57, #178).
- Keep green for success or live only: cool heat and the fastest line use ink (#154), the Mac GPU waiting line stays neutral (#169), and a planned cable pause shows no red (#64).
- Put user-facing Android copy in `strings.xml` (#124, #139, #212).
- Keep touch targets at 48dp or more (#73, #90, #142) and the type on H5, S5 and B5 (#89, #140).
- Keep Android code safe on API 29 (#147, #188).
