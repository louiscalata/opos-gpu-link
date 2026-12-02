# How GPU Link works

```text
Galaxy phone                                 Apple silicon MacBook
  Ask one question ─────── USB-C / ADB ──────► Companion
        │                                         │
        ▼                                         ▼
  Queue of phone models                      Nemotron 3.5 Bolt
  Run one model at a time                    MLX on the MacBook GPU
        │                                         │
        ▼                                         │
  Scoreboard rows ◄──── streamed MacBook answer ──┘
        │
        ▼
  Full answer → Notes
```

The phone streams each local answer into its own row. If the cable is pulled, the MacBook row pauses and keeps the text already shown. Phone answers can continue. The Front Page device band shows the computer, link status, and phone. Use Retry on an eligible row to rerun that model's answer.

Each phone approves its own pairing. One companion can serve two phones attached by USB-C. See [MLX setup](../companion/SETUP.md#mlx-on-apple-silicon) and [pairing and privacy](../README.md#usb-debugging-and-privacy).
