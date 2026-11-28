# Demo day: five-minute guide

## What people will see

Ask on a Galaxy Z Flip 6. Each ready model writes on its own newspaper-style card. USB-C links the phone to an M5 Pro MacBook Pro. NVIDIA's Bolt runs on the MacBook's Apple GPU. The [offline setup](../README.md#quick-start) uses local models. Wireless: coming later.

| Card | Model | Maker |
| --- | --- | --- |
| MacBook GPU | Nemotron 3.5 Bolt | NVIDIA |
| Phone lead | AceInstruct 1.5B | NVIDIA |
| Phone `m1` | Nemotron Mini 4B | NVIDIA |
| Phone `m2` | Qwen3.5-2B | Qwen (Alibaba) |
| Phone `m3` | LFM2 1.2B (baseline) | Liquid AI |
| Phone `m4` | Granite 4.1 3B | IBM |

## Before you start

- Charge the phone; keep it cool, unlocked, and unfolded.
- Connect a USB-C **data** cable.
- Start the phone app and its service. Have local phone model files ready; the stand-alone service does not load the `m1`–`m4` pool.
- Start the MacBook companion with the offline setup. Check it shows **Nemotron 3.5 Bolt**; leave it running.
- Approve the phone's USB debugging prompt. Use the [setup guide](../companion/SETUP.md#before-you-connect) to confirm adb shows it as authorized.
- For a new pairing, compare the six-digit codes. Tap **Allow** only if they match. In **Info**, check that the MacBook shows as connected.

## Five-minute flow

1. Start a five-minute timer at the first audience action. Ask your prepared question on **Main**.
2. Show the live MacBook and phone cards. Scroll. If the phone's pool cards (`m1`–`m4`) are ready, point out that `m3` is the baseline comparison.
3. Tap **Stop** while text arrives; wait for the cards to settle.
4. Show the connected MacBook in **Info**. Show **Settings**, then return to Main.
5. Fold the phone and show the cover screen. Stop the timer after the last action.

## If something goes wrong

- **Cable comes out:** The MacBook answer pauses with its text saved; phone answers can continue. Replug while the companion runs to continue.
- **Home screen after an update:** Open the app from its icon.
- **A model will not start:** Check the MacBook's model file, the program that runs it, and the model name shown at startup. Offline setup cannot fetch missing files. For a missing phone pool card, check the full app and local phone model files. See [computer setup](../companion/SETUP.md).
- **Need to stop an answer:** Tap **Stop** on the phone; wait for the cards to settle.

## Keep the demo setup

- Do not remove a saved pairing to force a new prompt.
- Do not restart adb. Leave the USB debugging server running.
- Do not uninstall the phone app.
