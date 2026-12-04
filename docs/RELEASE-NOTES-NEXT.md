# Next release notes

Draft for the next release. The current checkout is available to build from source. The published pre-release is an older debug build.

## In the current source

- Send one question to several local models. Phone models run one at a time while the computer’s GPU model can answer over USB-C. The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files.
- Follow framed scoreboard rows as they queue, answer, finish, show an error, or pause when the computer is unplugged. Front Page, Bus, and Mixed offer different layouts, and the scoreboard marks Fastest and Longest. The Front Page device band shows the computer, link status, and phone. Use Retry on an eligible row to rerun that model's answer.
- Read a full answer, save it to Notes, and preview a Tidy or Shorten rewrite before accepting it.
- Pair a Galaxy Z Flip6 and Galaxy Z Fold 8 separately with one computer using the code and approval shown for each phone.
- Run with local model files and bundled fonts. Provision the runtime and weights before using the setup offline.

## Documentation site

- The documentation site and README use the Two-Part Check wordmark. The two separate bars represent the phone and computer. The website includes an interactive signal trace, Reader mode, and a design guide. Long setup, compatibility and security pages include a section index.

## Verification on 67d8855

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or ANR lines and 0.00 MiB swap growth. The build remained installed after the run.

The notice was visible with the composer closed in Dark and Light at 1.0× and 1.5×. It cleared on edit or a new Send. TalkBack spoke the closed-composer notice once in the recorded Flip6 main trial.

On candidate 7ada976, one soak ask timed out with its draft retained. The cause remains undetermined.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, and the Flip6 cover handshake remain unverified. Two physical phones at once, phone airplane-mode operation, power use, and wireless operation remain unverified.

## Credits and accessibility

Open Info → Credits to find the author, licenses and sources offline. The app bundles the full font license texts.

In the Android app, open Info → Display and turn on Reader mode. Choose OpenDyslexic or Atkinson Hyperlegible. Both fonts are bundled and work offline.

## Setup

The [phone service guide](../phone-service/README.md#optional-startup-after-reboot-with-termuxboot) covers optional startup after reboot with Termux:Boot and a startup script.

See the [requirements and quick start](../README.md#requirements), [MLX setup](../companion/SETUP.md#mlx-on-apple-silicon), and [USB debugging and privacy](../README.md#usb-debugging-and-privacy).
