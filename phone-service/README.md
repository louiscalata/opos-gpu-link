# OPOS GPU Link phone service

The phone side of OPOS GPU Link. The computer companion reaches it through the USB forward; the Android app reads its state on the phone.

## Start the phone service

Needs Python 3.11+ and nothing else (standard library only). Copy this `phone-service/` directory to the phone, then run from that directory in a terminal app:

```sh
python3 -B run_link.py --label "My phone"
```

It starts two loopback servers and stops both on Ctrl-C:

- `127.0.0.1:8767`, which the computer companion reaches through the USB forward.
- `127.0.0.1:8765`, the app API the Android app reads (`GET /ai` for the session token, `GET` and `POST /api/ai`).

Pairing and answers are stored in `~/.local/state/opos`, or `$XDG_STATE_HOME/opos` when set. `--state-dir DIR` uses `DIR/opos`. Options: `--port`, `--app-port`, `--no-app-api`, `--label`, `--model FILE.gguf` (a model file the computer may copy) and `--state-dir`.

The phone lane is optional. To answer on the phone too, run an OpenAI-compatible server on the phone's loopback, such as llama.cpp's `llama-server`, and point the runner at it:

```sh
python3 -B run_link.py --phone-url http://127.0.0.1:8080/v1 --phone-model my-model
```

Without it, the phone lane shows as not ready and questions go to the computer.

The demo phone's pool has `m1` Nemotron Mini 4B by NVIDIA, `m2` Qwen3.5-2B by Qwen (Alibaba), `m3` LFM2 1.2B by Liquid AI (the baseline comparison), and `m4` Granite 4.1 3B by IBM. This stand-alone service does not load the pool. Those cards need the full OPOS phone app and its local model files; those files are not included here.

## Pairing controls

Allow, Not now (deny), Reopen and Forget need a proof that the request came from the OPOS app after a tap. On first start the service creates a control key in `app-control.json` (mode 0600, next to the pairing file). It is separate from the computer's key and survives Forget and re-pairing. The paired computer fetches it over the signed `GET /v1/app-control` route (at most 6 a minute) and installs it in the app. The app then signs each pairing action with it over the challenge in the snapshot (`gpu.link.control`); the challenge changes after every accepted proof. `forget` must name the computer with `expect`. The `control_check` action tests a proof and changes nothing else.

Without a valid proof these actions are refused with "Allow or forget a computer in the OPOS app." and nothing changes. A proof made for the previous challenge gets "Try again.". If `app-control.json` is unreadable it is left as is, one line is logged, and only these actions are refused.

Two operator switches, read when the service starts:

- `OPOS_GPU_LINK_APP_CONTROL=off`: emergency switch back to the old behaviour, with no proof needed. It logs a warning.
- `OPOS_GPU_LINK_FIRST_PAIR=1`: for a fresh phone. It accepts one Allow without a proof, only while no computer is paired and the control key has never been handed out, then turns itself off. During that pairing minute any app on the phone could approve a request, as before this change.

Still open: any app on the phone can fetch the page token from `GET /ai`, read questions and answers, ask, stop and retry. A separate app token is planned.

## What's inside

- `run_link.py`: the stand-alone runner.
- `src/opos/gpu_link_proto.py`: the signed wire format shared with the computer.
- `src/opos/gpu_link.py`: pairing, per-lane leases, pause on cable loss and resume on replug.
- `src/opos/gpu_link_server.py`: the bounded loopback listener.
- `src/opos/link_api.py`: the app API the runner serves: the token page, the lane snapshot, ask, cancel, retry and the pairing actions, plus the optional phone lane.
- `src/opos/app_control.py`: the control key and the proof check for the pairing actions.
- `src/opos/ai_answers.py`, `store.py`, `secure.py`: durable answers, private state files and loopback checks.
- `src/opos/ai_page.py`: the same endpoint as it runs inside the larger OPOS host app, with that app's phone models. Kept for reference; the runner doesn't use it.

## Tests

```sh
PYTHONPATH=src python3 -B -m unittest tests.test_run_link tests.test_link_api tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_app_control
```

The phone host test modules need the full OPOS phone host and are skipped in this public tree.
