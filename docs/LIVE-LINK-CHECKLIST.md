# Live link checklist

## Model cards

Ask on a Galaxy Z Flip 6. Each ready model writes on its own newspaper-style card. USB-C links the phone to an M5 Pro MacBook Pro. NVIDIA's Bolt runs on the MacBook's Apple GPU. The [offline setup](../README.md#quick-start) uses local models.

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
- Start the phone app and its service. Have the local phone model files ready; the stand-alone service does not load the four phone model cards (`m1`–`m4`).
- Start the MacBook companion with the offline setup and leave it running. To confirm GPU use, check that the terminal shows **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`** This is the only line that proves Bolt is on the MacBook GPU.
  - If it shows **`RUNNING ON CPU`**, **`is on the CPU`**, or **`Running on the CPU with a smaller model`** instead, Bolt is not on the GPU. Stop and fix that first: the MacBook card will be slow.
  - If a restart or fallback line names Bolt (`Model server for Nemotron 3.5 Bolt restarted.` or `A replacement for Nemotron 3.5 Bolt is ready after recovery.`), or a ready line ends with `GPU not rechecked after recovery.`, the earlier Bolt ready line no longer counts: a restart or fallback does not repeat the GPU check. Quit the companion with Ctrl-C, start it again, and wait for a fresh `GPU Link: Nemotron 3.5 Bolt is ready on the GPU.` before checking an answer. A line that names another model is about an extra MacBook model and needs no restart.
- Approve the phone's USB debugging prompt. Use the [setup guide](../companion/SETUP.md#before-you-connect) to confirm the MacBook sees the phone as allowed. The companion does not start the phone link until this is approved.
- Only if the phone asks for a new pairing, compare the six-digit codes and tap **Allow** only if they match. Do not remove the saved pairing to get this prompt.
- Then wait for **`GPU Link: Ready for questions on the phone.`** (or `Ready. Open GPU Link from the phone notification.`). In **Info**, check that the MacBook shows as connected.

## Check the link

Ask a question and confirm the selected cards stream text. For the full device checks, use the [hands-on runsheet](../HANDS-ON-RUNSHEET.md).

## If something goes wrong

- **Cable comes out:** The MacBook answer pauses with its text saved; phone answers can continue. Replug while the companion runs to continue.
- **Home screen after an update:** Open the app from its icon.
- **A model will not start:** Check the MacBook's model file, the program that runs it, and the model name shown at startup. If the terminal says `RUNNING ON CPU` or `Running on the CPU with a smaller model`, the MacBook card will be slow; check the model file and restart the companion. Offline setup cannot fetch missing files. For a missing phone model card, check the full app and local phone model files. See [computer setup](../companion/SETUP.md).
- **Need to stop an answer:** Tap **Stop** on the phone; wait for the cards to settle.
