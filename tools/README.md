# OPOS GPU Link checks

Run `python3 tools/show_preflight.py [--adb PATH] [--serial SERIAL]` for a short, read-only phone preflight checklist (device, thermal status, battery, display IDs, lock state). Point `--adb` (or `$ADB`) at the companion's own adb so the adb server is not restarted. See [HANDS-ON-RUNSHEET.md](../HANDS-ON-RUNSHEET.md).

The `battery:` line names the power source from the phone's battery report. If it says `AC powered: true` and `USB powered: false`, the line reads `Power: from the cable (AC)`. A false USB flag alone does not mean the cable is unplugged. The line states where power comes from, not whether the battery is actually charging.

Run from this checkout with Python 3.11+:

```sh
python3 -B tools/gpu-link-soak.py --rounds 250 --seed 271
python3 -B -m unittest discover -s tools -p 'test_*.py' -v
```

The simulated run exercises the companion's model turn queue with two fake phones. It uses 250 rounds by default (minimum 200) and a repeatable random seed for simulated cable pulls, hot-plugging and pairing events. It reports completed rounds, queue waits and stuck states. It opens no socket or device connection and does not measure inference speed, memory use or temperature.

For an owned local MLX server and two simulated phone identities, run:

```sh
python3 -B tools/gpu-link-soak.py --real-mlx \
  --mlx-python /absolute/path/to/mlx-venv/bin/python \
  --mlx-model /absolute/path/to/mlx-model --rounds 50 --phones 2
```

This mode starts the companion's `MlxBackend` on a free loopback port and uses
its `ServerSource` and `ModelTurnQueue`. Every tenth round cancels phone 1
mid-stream; every twelfth round closes phone 2's source to simulate a cable
pull. Those simulated events do not operate adb or a phone. The `wait_p50_s`
and `wait_p95_s` values measure request creation to first text event; queue
wait values measure admission to the model turn. The mode disables the answer
guard and system prompt to isolate backend and scheduling behavior, and stops
its owned server at exit.

Use the [live soak procedure](../HANDS-ON-RUNSHEET.md#6-thirty-minute-live-soak) to verify 30 minutes on the phone.
