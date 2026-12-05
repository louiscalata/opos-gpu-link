# OPOS GPU Link

Put your phone to good use. Local AI, right in your pocket.

Compare answers from a local phone model and an optional computer model over USB-C.

Build 68352ae · Galaxy Z Flip6 USB-C decode speeds measured 4 December 2026 (Pacific time)

[See the measured speeds and build-specific checks](https://louiscalata.github.io/opos-gpu-link/compatibility.html#speeds). The measured lineup includes NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0, NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context) and NVIDIA AceInstruct 1.5B.

[Build the scoreboard from source](https://louiscalata.github.io/opos-gpu-link/getting-started.html) · [Visit the project site](https://louiscalata.github.io/opos-gpu-link/) · [Browse the source](https://github.com/louiscalata/opos-gpu-link)

[Download the historical debug prerelease](https://github.com/louiscalata/opos-gpu-link/releases/tag/v0.1.0-demo). `v0.1.0-demo` shipped on 26 November 2026 with APKs r23j and r23k. Both predate the current scoreboard. Passing tests for that release included 587 for the computer companion, 136 for the phone side and 49 host test classes for the app.

## The feature

Ask on the phone. Each model streams its answer into its own row, so you can read the phone and computer answers side by side. The scoreboard shows which rows are working, which have finished, and which can be retried.

The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files.

## How it works

![The phone service and computer companion exchange questions and answers over USB-C. The companion uses a local model server such as llama.cpp. The phone app shows answers on the Front Page.](../../docs/diagrams/system.svg)

![The companion sends a shared key with the pairing request. Compare the code in the phone’s pairing prompt with the companion’s code, then tap Allow on the phone. The key signs authenticated work requests and replies.](../../docs/diagrams/pairing.svg)

![Phone models answer one at a time. Computer models can answer when connected. Each answer streams into its own row. If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available.](../../docs/diagrams/question.svg)

## The app in use

![Galaxy Z Flip6 Front Page crop with completion checks on two answer rows.](../captures/flip6-dark-front-page.png)

Galaxy Z Flip6 main screen. Dark captures show build 67d8855. Light captures show the earlier build d2efd27.

![Galaxy Z Flip6 crop with Retry buttons on two stopped phone model rows.](../captures/flip6-dark-retry.png)

Both Dark images were resized and cropped. The Front Page crop blanks the device band and omits the Bolt row. The Retry crop uses resizing and cropping only.

## Models in the historical rehearsal

In the rehearsals on 67d8855, the two computer lanes used Gemma 4 26B-A4B (QAT Q4_0) through llama.cpp Metal on an M5 Pro MacBook and NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context). Both were supervised by launchd.

| Where | Model |
| --- | --- |
| Computer | Gemma 4 26B-A4B (QAT Q4_0) |
| Computer | NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context) |
| Phone lead | NVIDIA AceInstruct 1.5B |
| Phone m1 | Nemotron Mini 4B |

Before the two-lane run on 3 December 2026, Bolt ran through MLX and later llama.cpp. Build d2efd27 used Gemma alone.

The recorded computer model file is `gemma-4-26B_q4_0-it.gguf`. Its SHA-256 is `3eca3b8f6d7baf218a7dd6bba5fb59a56ee25fe2d567b6f5f589b4f697eca51d`.

## Unplug during an answer

If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available. On the main screen, with the standard layout and a visible MacBook answer in progress, the banner can read “CABLE OUT · MacBook answer paused”.

## Heat meter

The device band shows the phone, computer and USB-C link. The heat meter shows cool and warm as plain ink text, and hot and worse as paper text on an ink chip.

## What stays private

The models run on your own devices once the tools and model files are installed. Other apps on the phone can read questions and answers.

![The phone model, saved notes and Rewrite stay on the phone. The paired computer receives the questions sent to its local model and returns its answers over USB-C.](../../docs/diagrams/privacy.svg)

GitHub private vulnerability reporting is disabled. Open a minimal public issue requesting a private channel. Keep vulnerability details out of the issue. See the [repository security policy](https://github.com/louiscalata/opos-gpu-link/blob/main/SECURITY.md).

## What you need

- An Android phone with the GPU Link app, a phone service and a compatible local model.
- For computer answers, a USB-C data cable, Android Platform-Tools, the companion and a compatible model server.
- For multiple phone rows, the separate OPOS host app and its model files.

[Follow the build and pairing instructions](https://louiscalata.github.io/opos-gpu-link/getting-started.html).

## Where it stands

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

The unsent-Send notice was visible with the composer closed in Dark and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed. On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified.

## Running costs

The local models have no API fee or subscription. The phone and computer use your hardware.

## Licence and credits

Louis Calata · The source is Apache-2.0. Fonts, runtimes and model weights carry their own terms. See the [project credits](https://louiscalata.github.io/opos-gpu-link/credits.html) and [third-party notices](https://github.com/louiscalata/opos-gpu-link/blob/main/THIRD_PARTY.md).

---

## Studio handoff

The replacement page ends at Licence and credits. Use the tagline for the hero. Use the one-line pitch for the description and Open Graph description. Use the title “OPOS GPU Link — for the love of”.

### Uploads

| Repository asset | Studio placement |
| --- | --- |
| `docs/diagrams/system.svg` | How it works, first |
| `docs/diagrams/pairing.svg` | How it works, second |
| `docs/diagrams/question.svg` | How it works, third |
| `docs/diagrams/privacy.svg` | What stays private |
| `site/assets/flip6-dark-front-page.png` | The app in use, first, default Dark |
| `site/assets/flip6-d2efd27-front-page.png` | First capture, earlier Light variant |
| `site/assets/flip6-dark-retry.png` | The app in use, second, default Dark |
| `site/assets/flip6-d2efd27-retry.png` | Second capture, earlier Light variant |

Use the alt text from the replacement copy. Embed the original SVG files as images and preserve their embedded styles. Set the studio page's CSS `color-scheme` to its active palette so the diagrams inherit the right scheme. **CONFIRM** that the studio preserves those styles and check the preview in light, dark and forced colors.

Frame the Flip6 captures with a 1px border using the studio's muted text color for the active palette. Keep the original capture pixels and use the same framing for the earlier Light captures.

Review records and source links before restoring any historical speed, quality or pricing figures. Those sections and their figures are omitted from this replacement.

### Live copy replacement table

Old text below comes from the live page. Use the replacement page above for copy and placement.

| Live element | Exact old text | Replacement |
| --- | --- | --- |
| Hero tagline | Put your phone to good use: private AI, right in your pocket. | Put your phone to good use. Local AI, right in your pocket. |
| Hero subline | Local, offline, and private. No cloud. | Compare answers from a local phone model and an optional computer model over USB-C. |
| Update line | updated 26 Nov 2026 | updated 4 Dec 2026 |
| Hero status | Preview · tested on one Galaxy Z Flip 6 | Build 68352ae · Galaxy Z Flip6 USB-C decode speeds measured 4 December 2026 (Pacific time)

[See the measured speeds and build-specific checks](https://louiscalata.github.io/opos-gpu-link/compatibility.html#speeds). The measured lineup includes NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0, NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context) and NVIDIA AceInstruct 1.5B. |
| Hero download and links | Download v0.1.0-demo on GitHub (preview, sideload only) | [Build the scoreboard from source](https://louiscalata.github.io/opos-gpu-link/getting-started.html) · [Visit the project site](https://louiscalata.github.io/opos-gpu-link/) · [Browse the source](https://github.com/louiscalata/opos-gpu-link) · [Download the historical debug prerelease](https://github.com/louiscalata/opos-gpu-link/releases/tag/v0.1.0-demo) |
| The feature | A Galaxy Z Flip 6 plugged into a MacBook with a USB-C cable. NVIDIA Nemotron 3.5 Bolt E4B runs on the computer’s GPU, not in a data center. | In the rehearsals on 67d8855, the two computer lanes used Gemma 4 26B-A4B (QAT Q4_0) through llama.cpp Metal on an M5 Pro MacBook and NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context). Both were supervised by launchd. |
| The feature | Prompts and answers stay on the machines in front of you, not in the cloud. Airplane mode on the real phone is not verified yet. | The models run on your own devices once the tools and model files are installed. On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. |
| The feature | When the cable is in and the link is up, a green line reads “CONNECTED · MacBook over USB-C.” Lanes that are streaming or thinking show a green Working… line. A heat meter in the header stays green while the phone is cool and turns red from warm up. | The device band shows the phone, computer and USB-C link. The heat meter shows cool and warm as plain ink text, and hot and worse as paper text on an ink chip. |
| The feature | The Flip’s cover screen can show a small link schematic; that Design lab view is off by default. | Remove. |
| How it works, image alt and text alternative | Wireless support is planned. | Use the three How it works SVGs with their listed alt text. Place the fourth under What stays private. |
| The app in use | These captures show the live phone pool. | Galaxy Z Flip6 main screen. Dark captures show build 67d8855. Light captures show the earlier build d2efd27. |
| Gallery caption | The full phone view, with the cable link and model summary. | Galaxy Z Flip6 main screen. Dark captures show build 67d8855. Light captures show the earlier build d2efd27. |
| Gallery caption | Phone · USB-C connection · MacBook. | Remove with the earlier gallery. |
| Gallery caption | The connected computer GPU answer. | Remove with the earlier gallery. |
| Gallery caption | m1 · Nemotron Mini 4B | Remove with the earlier gallery. |
| Gallery caption | m2 · Qwen3.5-2B | Remove with the earlier gallery. |
| Gallery caption | m3 · LFM2 1.2B · baseline | Remove with the earlier gallery. |
| Gallery caption | m4 · Granite 4.1 3B | Remove with the earlier gallery. |
| Gallery caption | The same session in landscape, with the phone and MacBook answers side by side. | Remove with the earlier gallery. |
| Phone pool heading | The live phone pool | Models in the rehearsal |
| Phone pool paragraph | The phone lanes run in the order shown. Nemotron 3.5 Bolt is primary on the computer GPU. | Before the two-lane run on 3 December 2026, Bolt ran through MLX and later llama.cpp. Build d2efd27 used Gemma alone. |
| Bolt card label | Primary · computer GPU | Label the Bolt card as a second computer lane. |
| Unplug | When the cable is pulled mid-answer, the computer lanes pause and the phone lanes keep going. The banner reads “CABLE OUT · MacBook paused, nothing lost,” and the status reads “Paused — plug the cable back in.” That pause uses inverted ink, not error red. Plug the cable back in and the computer lanes carry on from the same word. This was tested mid-answer on a Galaxy Z Flip 6 on 26 Nov 2026. | If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available. On the main screen, with the standard layout and a visible MacBook answer in progress, the banner can read “CABLE OUT · MacBook answer paused”. |
| What stays private | Private: runs on your phone and your own computer, not in the cloud. | The models run on your own devices once the tools and model files are installed. Other apps on the phone can read questions and answers. |
| What you need, phone | Galaxy Z Flip 6 (the only phone tested) | An Android phone with the GPU Link app, a phone service and a compatible local model. |
| What you need, companion | A computer running the desktop companion | For computer answers, a USB-C data cable, Android Platform-Tools, the companion and a compatible model server. |
| What you need, Apple silicon | Mac (Apple silicon) — tested on a MacBook (not verified on a fresh computer) | Move to Models in the historical rehearsal. In the rehearsals on 67d8855, the two computer lanes used Gemma 4 26B-A4B (QAT Q4_0) through llama.cpp Metal on an M5 Pro MacBook and NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context). Both were supervised by launchd. |
| Where it stands, link | Green CONNECTED · MacBook over USB-C line, and CABLE OUT · MacBook paused, nothing lost when the cable comes out mid-answer | The device band shows the phone, computer and USB-C link. |
| Where it stands, states and heat | Green Working… line on streaming or thinking lanes, and a heat meter that is green while cool and red from warm up | The heat meter shows cool and warm as plain ink text, and hot and worse as paper text on an ink chip. |
| Where it stands, unplug | Pause on unplug and resume on replug, including a mid-stream test on a Galaxy Z Flip 6 (26 Nov 2026) | If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available. |
| Where it stands, startup | Offline-by-default start scripts | The models run on your own devices once the tools and model files are installed. |
| Where it stands, output check | A word-salad detector is in the latest main build. It stays off until the computer companion is restarted on that build. | Remove |
| Where it stands, schematic | The cover-screen link schematic is in Design lab and is off by default | Remove |
| Where it stands, verification | Not verified yet: airplane mode on the real phone | Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. |
| Where it stands, fresh computer | Not verified yet: a fresh computer | Other computer configurations have not been verified for this build. |
| Where it stands, unverified coverage | Not verified yet: other phones | The unsent-Send notice was visible with the composer closed in Dark and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed. On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. |
| Quality and price lead | Running locally has no API fee and no subscription — $0 per use, on hardware you already own. | The local models have no API fee or subscription. The phone and computer use your hardware. |
| Quality snapshot | These rows belong to the earlier tests and are separate from the live phone pool above. | Remove with historical quality and pricing tables |
| Quality header | Where it runs | Remove with historical quality and pricing tables |
| Quality, Bolt row | OPOS GPU Link, on the MacBook | Remove with historical quality and pricing tables |
| Quality, Gemma row | MacBook, comparison only | Remove with historical quality and pricing tables |
| Quality, LFM2 row | Flip, on-device (comparison) | Remove with historical quality and pricing tables |
| Price lead | OPOS GPU Link: $0 API fee or subscription, for this demo and every use. | The local models have no API fee or subscription. The phone and computer use your hardware. |
| Price lead | Official hosted API rates and consumer plans are in the table. | Remove with historical quality and pricing tables |
| Price, Bolt row | NVIDIA Nemotron 3.5 Bolt E4B (GPU Link) | Remove with historical quality and pricing tables |
| Price, phone row | Flip on-device models | Remove with historical quality and pricing tables |
| Price, Gemini 4 Carbon cell | $2 / $10 through 30 Nov 2026; $4 / $20 from 1 Dec 2026 | Remove with historical quality and pricing tables |
| Price methodology | Gemini 4 Carbon’s API rate is $2 / $10 through 30 Nov 2026 and $4 / $20 from 1 Dec 2026. | Remove with historical quality and pricing tables |
| Planned work | Wireless support | Remove |
| Hero subline opening | Small models run on the phone. The bigger model runs on your computer’s GPU, over the cable. | Compare answers from a local phone model and an optional computer model over USB-C. |
| `description` and `og:description` | Put your phone to good use: private AI, right in your pocket. Small models run on your phone; a bigger model runs on your own computer's GPU over USB-C. | Compare answers from a local phone model and an optional computer model over USB-C. |
| Phone pool timing sentence | Each phone generation speed is from one prompt and one run per model, not an average. | Remove with the historical timing figures |
| Heat section, computer timing | The MacBook running NVIDIA Nemotron 3.5 Bolt E4B over the cable barely changed: 9.0 seconds with the phone cool, under 10 seconds with the phone hot. | Remove with the historical timing figures |
| Privacy table, setup downloads | First-time setup can download runtimes and models unless you choose no-download. | The models run on your own devices once the tools and model files are installed. |
| Section | Heat changes speed | Heat meter. Remove the historical chart. |
| Section | Quality and price | Running costs. Remove Quality, Price and How these figures were gathered. |
| Section | Planned work | Remove the section. |
| Section | Licence | Licence and credits |
