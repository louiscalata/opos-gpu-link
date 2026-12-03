# How GPU Link works

## System overview

![The phone app and computer companion exchange questions and answers over USB-C. The companion talks to a local model server such as llama.cpp. The phone shows the answers on the Front Page.](diagrams/system.svg)

The phone app and computer companion exchange questions and answers over USB-C. The companion talks to a local model server such as llama.cpp. The phone shows the answers on the Front Page.

The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files. See [companion setup](../companion/SETUP.md#start-the-companion).

## Pairing and trust

![The companion sends a shared key with the pairing request. Compare the codes and tap Allow on the phone to approve the pairing. The companion and phone service then use the shared key to sign requests and replies.](diagrams/pairing.svg)

The companion sends a shared key with its pairing request. Compare the six-digit code on the phone with the companion dialog or headless terminal and tap **Allow** if they match. The companion and phone service then use the shared key to sign requests and replies. The paired companion also delivers a separate pairing-control key to the Android app.

Android's USB debugging approval is separate. Each phone approves its own pairing. Simulations cover the companion serving two USB-connected phones. Two physical phones at once have not been verified. See [pairing and privacy](../README.md#usb-debugging-and-privacy) and [security limits](../SECURITY.md#known-limits).

## One question's journey

![Ask sends the question to the configured models. Each answer streams into its own row. Unplugging pauses the computer row after the link times out, keeping the text shown. Replugging can continue it if the companion and paused turn are still available.](diagrams/question.svg)

The question goes to the configured models, and each answer streams into its own row. Phone models run one at a time. If the cable disconnects, the computer row pauses after the link times out and keeps the text already shown. Phone answers can continue. If the companion and paused turn are still available, reconnecting lets the computer generate a continuation from any retained text.

The Front Page device band shows the computer, link status, and phone. Use **Retry** on an eligible row to rerun that model's answer. In the compact ledger, **Fastest** compares timed completed answers and **Longest** compares completed answer word counts. The Front Page summary can include partial text in **Longest answer**.

## What stays where

![The phone model, saved notes and Rewrite stay on the phone. The paired computer receives the questions sent to its local model and returns its answers over USB-C.](diagrams/privacy.svg)

Phone inference, saved notes and Rewrite stay on the phone. The paired computer receives the questions sent to its local model and returns its answers over USB-C. Other apps on the phone may be able to reach the phone service. See [security limits](../SECURITY.md#known-limits).
