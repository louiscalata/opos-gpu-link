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

Port 8080 here is the phone's own model server, not a port on the computer.

Without it, the phone lane shows as not ready and questions go to the computer.

The demo phone's lead card is AceInstruct 1.5B by NVIDIA. Its pool has `m1` Nemotron Mini 4B by NVIDIA, `m2` Qwen3.5-2B by Qwen (Alibaba), `m3` LFM2 1.2B by Liquid AI (the baseline comparison), and `m4` Granite 4.1 3B by IBM. This stand-alone service does not load the pool. Those cards need the full OPOS phone app and its local model files; those files are not included here.

## What's inside

- `run_link.py`: the stand-alone runner.
- `src/opos/gpu_link_proto.py`: the signed wire format shared with the computer.
- `src/opos/gpu_link.py`: pairing, per-lane leases, pause on cable loss and resume on replug.
- `src/opos/gpu_link_server.py`: the bounded loopback listener.
- `src/opos/link_api.py`: the app API the runner serves: the token page, the lane snapshot, ask, cancel, retry and the pairing actions, plus the optional phone lane.
- `src/opos/ai_answers.py`, `store.py`, `secure.py`: durable answers, private state files and loopback checks.
- `src/opos/ai_page.py`: the same endpoint as it runs inside the larger OPOS host app, with that app's phone models. Kept for reference; the runner doesn't use it.

## Tests

```sh
PYTHONPATH=src python3 -B -m unittest tests.test_run_link tests.test_link_api tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_ai_page_web_status tests.test_computer_words
```

The phone host test modules need the full OPOS phone host and are skipped in this public tree.
