# Security

Please report vulnerabilities privately through [GitHub security advisories](https://github.com/louiscalata/opos-gpu-link/security/advisories/new). Do not open a public issue, pull request, or discussion with exploit details.

This is an early demo. It has not been independently audited, and nothing here is a security certification.

## Scope

OPOS GPU Link is a local, offline-first setup: an Android app, a loopback phone service, and a computer companion that talks to a local model server. The companion reaches the phone service through a USB-C `adb` forward. Pairing uses a six-digit compare-and-allow step, and later requests are signed.

In scope: the code in this repository, the pairing and signed-request path, the loopback services, and the published debug APK and companion builds.

Out of scope: third-party model servers and model files, `adb` itself, and the private host app that is not in this repository.

## Known limits

The phone services listen on the phone itself (loopback, 127.0.0.1), so only apps on that phone can reach them. Pairing checks a six-digit code before saving a computer, and the computer signs every later request.

- Once a computer is paired, pairing actions (Allow, Not now, Reopen, Forget) need a proof from the OPOS app, made with a key the paired computer's companion delivers over USB. The key is bound to the pairing: Forget, or pairing a different computer, makes a new key, so a former computer's copy is useless.
- First pairing is open by design. While no computer is paired, Allow, Not now and Reopen need no proof, so a fresh phone can pair and three refusals cannot close pairing until a restart. In that state any app on the phone can enrol and approve its own computer, or deny and reopen pairing. The phone is the side asking to connect, so no approval step on the phone is needed. Forget and pairing a different computer clear the saved pairing before the key is replaced, so a failed write leaves either the old pairing with its old key or no pairing, never a paired computer without its key. The saved pairing, once there is one, is protected. `OPOS_GPU_LINK_FIRST_PAIR=0` closes first pairing by requiring a proof for it too (strict mode, not the default).
- The local page at `GET /ai` shows the session token by design; the OPOS app gets its token there. Any app on the phone can fetch it and then read questions and answers, ask, stop and retry. It cannot allow, deny, reopen or forget a paired computer.
- `OPOS_GPU_LINK_APP_CONTROL=off` turns the proof check off. Use it only in an emergency.
- If the paired computer is gone and the app never got its key, Forget on the phone cannot work. Recovery is an operator step on the phone: stop the phone service, delete `gpu-link-pc.json` and `app-control.json` from its state directory, start it again and pair the new computer.
- The Mac companion checks the SHA-256 of every model it downloads. It reuses a saved check for a cached model only while the file's identity (device, inode, size, modified and changed times) is unchanged; any change makes it read and hash the file again.

Keep unknown apps off the demo phone, and pair the demo Mac before the show so the phone is never unpaired in front of an audience.

Details: [pairing controls](phone-service/README.md#pairing-controls).

## Please include

- The commit or release you tested
- What you expected, and what happened
- A minimal way to reproduce it, without keys, pairing codes, or model-server credentials

There is no bounty program.
