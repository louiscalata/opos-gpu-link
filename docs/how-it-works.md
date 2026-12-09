# How GPU Link works

## System overview

![The phone service and computer companion exchange questions and answers over USB-C. The companion uses a local model server such as llama.cpp. The phone app shows answers on the Front Page.](diagrams/system.svg)

The phone service and computer companion exchange questions and answers over USB-C. The companion uses a local model server such as llama.cpp. The phone app shows answers on the Front Page.

The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files. See [companion setup](../companion/SETUP.md#start-the-companion).

## Pairing and trust

![The companion sends a shared key with the pairing request. Compare the code in the phone’s pairing prompt with the companion’s code, then tap Allow on the phone. The key signs authenticated work requests and replies.](diagrams/pairing.svg)

The companion sends a shared key with its pairing request. Compare the six-digit code in the phone’s “Pair with …?” prompt with the code in the companion’s terminal or, for a windowed launch, its Pairing code dialog. Tap **Allow** if the codes match. The shared key signs authenticated work requests and replies. The paired companion also delivers a separate pairing-control key to the Android app.

Android's USB debugging approval is separate. Each phone approves its own pairing. Simulations cover the companion serving two USB-connected phones. Two physical phones at once have not been verified. See [pairing and privacy](../README.md#usb-debugging-and-privacy) and [security limits](../SECURITY.md#known-limits).

## One question's journey

![Phone models answer one at a time. Computer models can answer when connected. Each answer streams into its own row. If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available.](diagrams/question.svg)

The question goes to the configured models, and each answer streams into its own row. Phone models run one at a time. If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available. Phone answers can continue.

The Front Page device band shows the computer, link status, and phone. Use **Retry** on a stopped or failed row when available to rerun it. In the compact ledger, **Fastest** compares timed completed answers and **Longest** compares completed answer word counts. The Front Page summary can include partial text in **Longest answer**.

## What stays where

![The phone model, saved notes and Rewrite stay on the phone. The paired computer receives the questions sent to its local model and returns its answers over USB-C.](diagrams/privacy.svg)

Phone inference, saved notes and Rewrite stay on the phone. The paired computer receives the questions sent to its local model and returns its answers over USB-C. Other apps on the phone can read questions and answers through the phone service. See [security limits](../SECURITY.md#known-limits).

## Follow-up questions

See [follow-up questions](follow-ups.md) for the Follow up button, the context packed into a follow-up, its limits and the anti-loop notes. Status: development build only; not on main and not in a published release.
