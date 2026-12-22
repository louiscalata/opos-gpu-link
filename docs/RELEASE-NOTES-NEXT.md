# Next release notes

Draft for the next release. Build these changes from source. The published prerelease is an older debug build.

## In the current source

- Send one question to several local models. Phone models run one at a time while the computer’s GPU model can answer over USB-C. The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files.
- Follow framed scoreboard rows as they queue, answer, finish or show an error. If you unplug during a computer answer, the row can show Paused and keep the text already shown. Front Page, Bus, and Mixed offer different layouts, and the scoreboard marks Fastest and MOST WORDS. The Front Page device band shows the computer, link status, and phone. Use Retry on a stopped or failed row when available to rerun it.
- Open a full answer and tap **Save to Notes**. Preview **Tidy prose** or **Shorten to bullets** before accepting the rewrite.
- Pair a Galaxy Z Flip6 and Galaxy Z Fold 8 separately with one computer using the code and approval shown for each phone.
- Run with local model files and bundled fonts. Install the runtime and model files before going offline.

## Documentation site

- The documentation site and README use the Two-Part Check wordmark. The two separate bars represent the phone and computer. The website includes an interactive signal trace, Reader mode, and a design guide. Long setup, compatibility and security pages include a section index.

## Verification on 67d8855

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

The unsent-Send notice was visible with the composer closed in Dark and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

One of 15 Sends was unconfirmed in the 3 December 2026 soak on 67d8855, and tapping Send again recovered it. The 4 December 2026 soak had none in 15. In the 4 December 2026 prompt rehearsals on the same build, 2 of 55 first Sends on the Flip6 showed the unsent-Send notice, and one more tap on Send worked each time.

In those prompt rehearsals every model on both phones answered all three prompts correctly (prompts 1 and 2 in two rounds, prompt 3 in three). The two computer rows showed Done first, in under 2 seconds. The slowest row was Nemotron Mini 4B on the phone. Time until all four rows showed Done:

1. "What is 48 divided by 6? Reply with just the number." About 20 seconds on the Flip6 and 10 on the Fold.
2. "A GPU is designed to do many similar calculations in parallel. A CPU is designed for a wide range of general-purpose tasks. Using those facts, how does a GPU differ from a CPU? Answer in one sentence." About 35 seconds on the Flip6 and 20 on the Fold.
3. "In one sentence, name the planet closest to the Sun." About 20 seconds on the Flip6 and 10 on the Fold.

Stop was rehearsed six times on 4 December 2026 with "What does a GPU do?", five seconds after Send. Left running, the phone rows took 70 to 125 seconds. Bolt had finished every time, AceInstruct stopped mid-answer with 22 to 53 words kept, Nemotron Mini stopped before its first word, and Nemotron Nano 4B ended as Done in three of the six runs. Retry after Stop was rehearsed on the Flip6: the stopped Nemotron Mini row reached Done in about 30 seconds (55 words), and the stopped AceInstruct row restarted at once and reached Done in about 60 seconds (243 and 266 words). The other three rows did not change and the question box stayed empty. On the Fold, Retry after Stop is not verified.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified.

## Credits and accessibility

Open Info → Credits to find the author, licenses and sources offline. The app bundles the full font license texts.

In the Android app, open Info → Display and turn on Reader mode. Choose OpenDyslexic or Atkinson Hyperlegible. Both fonts are bundled and work offline.

## Setup

The [phone service guide](../phone-service/README.md#optional-startup-after-reboot-with-termuxboot) covers optional startup after reboot with Termux:Boot and a startup script.

See the [requirements and quick start](../README.md#requirements), [MLX setup](../companion/SETUP.md#mlx-on-apple-silicon), and [USB debugging and privacy](../README.md#usb-debugging-and-privacy).
