# Security

Please report vulnerabilities privately through [GitHub security advisories](https://github.com/louiscalata/opos-gpu-link/security/advisories/new). Do not open a public issue, pull request, or discussion with exploit details.

This is an early demo. It has not been independently audited, and nothing here is a security certification.

## Scope

OPOS GPU Link is a local, offline-first setup: an Android app, a loopback phone service, and a computer companion that talks to a local model server. The companion reaches the phone service through a USB-C `adb` forward. Pairing uses a six-digit compare-and-allow step, and later requests are signed.

In scope: the code in this repository, the pairing and signed-request path, the loopback services, and the published debug APK and companion builds.

Out of scope: third-party model servers and model files, `adb` itself, and the private host app that is not in this repository.

## Known limits

In this repository's early demo build, the phone services listen on the phone itself (loopback, 127.0.0.1), so only apps on that phone can reach them. Pairing checks a six-digit code before saving a computer, and the computer signs later requests.

- The phone service's local page gives out a session token for its controls. Another app on the same phone can use it to read a waiting pairing code and send Allow without a tap. This issue concerns local apps on that phone.
- The Mac companion checks newly downloaded files. For a cached model, it can trust a saved check if the size and modified time still match, without reading the model again. This matters if another process can change the companion's cache.

Keep unknown apps off the demo phone. Comparing the six-digit code and tapping Allow only for a computer you recognize protects a normal pairing, but it does not stop another app on the same phone from using the first limit above.

## Please include

- The commit or release you tested
- What you expected, and what happened
- A minimal way to reproduce it, without keys, pairing codes, or model-server credentials

There is no bounty program.
