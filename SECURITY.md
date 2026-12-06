# Security

GitHub private vulnerability reporting is disabled. Open a minimal public issue requesting a private channel. Keep vulnerability details out of the issue.

OPOS GPU Link has not been independently audited.

## Scope

OPOS GPU Link is a local, offline-first setup: an Android app, a loopback phone service, and a computer companion that talks to one or more local model servers. The companion reaches the phone service through a USB-C `adb` forward. Pairing uses a six-digit compare-and-allow step, and later requests are signed.

In scope: the code in this repository, the pairing and signed-request path, the loopback services, and the published debug APK and companion builds.

Out of scope: third-party model servers and model files, `adb` itself, and the separate OPOS host app (not in this repository).

## Known limits

The phone services listen on the phone itself (loopback, 127.0.0.1), so they are not reachable from the network. Apps on the phone can connect directly. The computer companion connects through the USB-C ADB forward. Pairing saves a computer only after Allow on the phone with that computer's six-digit code. The paired computer signs authenticated work requests. The protocol greeting is unsigned. Other apps on the phone can read the code, so it does not protect the first pairing from them; see below.

- By default, once a computer is paired, pairing actions (Allow, Not now, Reopen, Forget) need a valid proof made with a key the paired computer's companion delivers to the GPU Link app over USB. The key is bound to the pairing: Forget, or pairing a different computer, makes a new key, so a former computer's copy is useless.
- First pairing needs no proof by default. A computer asks to pair, and its request waits until Allow on the phone with the matching six-digit code. The GPU Link app gets its key only from a paired computer, so Allow, Not now and Reopen can proceed without a proof under the default first-pairing rules. Three refused or expired requests close pairing. Reopen opens it again without a restart.
- While no computer is paired, any app on the phone can read the code, enrol and approve its own computer, or deny and reopen pairing. A computer paired that way is protected like any other and the GPU Link app never gets its key, so Forget on the phone is refused and your own computer cannot pair until the recovery step below. Until then that computer receives the questions sent to it and their answers. `OPOS_GPU_LINK_FIRST_PAIR=0` requires a proof for the first pairing too (strict mode, not the default; pairing controls, linked below, explains the temporary override needed to pair in that mode).
- Forget and pairing a different computer clear the saved pairing before the key is replaced, so a failed write leaves either the old pairing with its old key or no pairing, never a paired computer without its key.
- The local page at `GET /ai` shows the page token by design; the GPU Link app gets its token there. Any app on the phone can fetch it and then read questions and answers, ask, stop and retry. Once a computer is paired, the token alone cannot allow, deny, reopen or forget, unless `OPOS_GPU_LINK_APP_CONTROL=off`.
- `OPOS_GPU_LINK_APP_CONTROL=off` turns the proof check off. Use it only in an emergency.
- If the app never got the paired computer's key (the computer is gone, or another app paired it), Forget on the phone cannot work. If another app paired it, remove that app before recovery. Stop the phone service, delete `gpu-link-pc.json` and `app-control.json` from its state directory, then start it and pair your computer immediately. In default mode Allow needs no proof; in strict mode start with `OPOS_GPU_LINK_APP_CONTROL=off` for that pairing, then restart without it. Alternatively, start once with `OPOS_GPU_LINK_APP_CONTROL=off`, Forget on the phone, pair your computer, then restart without it. While `OPOS_GPU_LINK_APP_CONTROL=off` is set, the page token alone can control pairing.
- The Mac companion checks the SHA-256 of every model it downloads. It reuses a saved check for a cached model only while the file's identity (device, inode, size, modified and changed times) is unchanged; any change makes it read and hash the file again.

Keep unknown apps off the phone, and pair your computer before other apps are installed so the phone is not left unpaired.

Details: [pairing controls](phone-service/README.md#pairing-controls).

## Please include

- The commit or release you tested
- What you expected, and what happened
- A minimal way to reproduce it, without keys, pairing codes, or model-server credentials

There is no bounty program.
