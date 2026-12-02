# How GPU Link works

```text
Galaxy phone                                 Computer
  Ask one question ─────── USB-C / ADB ──────► Companion
        │                                         │
        ▼                                         ▼
  Queue of phone models                      Computer's GPU model
  Run one model at a time
        │                                         │
        ▼                                         │
  Scoreboard rows ◄──── streamed computer answer ─┘
        │
        ▼
  Full answer → Notes
```

The phone streams each local answer into its own row. If the cable is pulled, the computer row pauses and keeps the text already shown. Phone answers can continue. The Front Page device band shows the computer, link status, and phone. Use Retry on an eligible row to rerun that model's answer.

Each phone approves its own pairing. One companion can serve two phones attached by USB-C. See [companion setup](../companion/SETUP.md#start-the-companion) and [pairing and privacy](../README.md#usb-debugging-and-privacy).
