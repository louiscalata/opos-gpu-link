# Google Play flavor design

Status: design only. This document defines a Play build whose computer lane works without Termux, a Python
phone service, developer options, USB debugging, or `adb`. It does not claim an App Bundle, device test, or
Play review has passed.

## Existing boundary

The documented setup starts a Python phone service in Termux, opens the Android app, and uses USB debugging
for the computer link. The service exposes a signed companion link on phone loopback port `8767` and an app
API on `8765`. The companion makes an `adb` forward, invokes `am start`, sends the pairing-control key
through `run-as`, and enrols through `adb shell nc`. See [README.md L87-L93](../README.md#L87-L93),
[phone-service/README.md L3-L18](../phone-service/README.md#L3-L18), and
[AdbBridge L628-L729](../companion/opos_gpu_link.py#L628-L729).

USB debugging gives the trusted computer broader Android Debug Bridge access than GPU Link pairing. The app
API's `GET /ai` exposes the page token to other apps on the phone; those apps can then read questions and
answers. These are properties of the sideload setup, not protections to carry into Play. See
[README.md L125-L131](../README.md#L125-L131), [SECURITY.md L23](../SECURITY.md#L23), and
[link_api.py L1-L25](../phone-service/src/opos/link_api.py#L1-L25).

## Build boundary

| Flavor | Artifact and behavior | Source and build rule |
| --- | --- | --- |
| `sideload` | The existing debug APK and `adb`/phone-service behavior stay unchanged. | Keep `android/scripts/build-debug-apk.sh`: it builds debug APKs signed with the developer's debug keystore (CI supplies its own temporary debug keystore). Compile shared Java plus `android/app/src/sideload/java`. [build-debug-apk.sh L40-L70](../android/scripts/build-debug-apk.sh#L40-L70) |
| `play` | A release Android App Bundle with a self-contained computer lane. | Add `android/scripts/build-play-bundle.sh` for shared Java plus `android/app/src/play/java`, `aapt2 --proto-format`, R8 shrinking, and `bundletool`. The release build is not debuggable. Retain the R8 mapping file for Play. Sign the upload bundle with an upload key accessed from the macOS Keychain; Google Play App Signing holds the app signing key. For Linux CI, accept explicit test-signing inputs from an ephemeral keystore generated for that job; inspect its signature and discard it after the job. Never use the upload key for CI test signing. Transform the main manifest, including permissions and the service. [AndroidManifest.xml L2-L11](../android/app/src/main/AndroidManifest.xml#L2-L11), [AndroidManifest.xml L35-L55](../android/app/src/main/AndroidManifest.xml#L35-L55) |

These repository builds invoke SDK tools directly, not Gradle; the release target is
`android/scripts/build-play-bundle.sh`, not `bundleRelease`. Keep SDK, version, and manifest values in the two
scripts and `build.gradle` aligned by a CI parity check. This document does not claim a Play artifact was built.

Both flavors come from one source tree. Shared UI code calls a small link-state interface. A sideload
adapter preserves `AiClient`'s HTTP behavior; a Play adapter uses direct in-process calls. The existing
client fetches a page token and calls `127.0.0.1:8765`, so the split must include its call sites without
changing sideload behavior.
[AiClient.java L17-L23](../android/app/src/main/java/os/opos/launcher/AiClient.java#L17-L23),
[AiClient.java L57-L106](../android/app/src/main/java/os/opos/launcher/AiClient.java#L57-L106).

The build tests must inspect each flavor's packaged manifest, compiled classes, permissions, service type,
entry points, bundle contents, `debuggable=false`, R8 mapping output, and signing identity. The upload key authenticates bundle submission; installed
APK updates depend on package identity, the Play app-signing certificate, and applicable signing lineage.
Compare the debug certificate with the configured Play app-signing identity and test install and update behavior
on a device. [build-debug-apk.sh L64-L68](../android/scripts/build-debug-apk.sh#L64-L68).

## In-app link service

The Play app owns the link state and answer store. Port the phone service's link side to Java: byte framing,
validation, HMAC request and reply signatures, pairing state, leases, work and status routes, text posts, and
answer persistence. Network enrolment requires companion code and its own protocol revision; work, status,
and text messages keep `PROTO = 2` signing. Port `g1`–`g3` work/status routes; Play refuses the phone-model
`/v1/models/<sha256>` download and Range requests with a signed `model` error. Test that refusal without
streaming; keep Python model-stream reply vectors for sideload. The Python protocol defines framing and signatures.
[gpu_link_proto.py L12-L29](../phone-service/src/opos/gpu_link_proto.py#L12-L29),
[gpu_link_proto.py L31-L44](../phone-service/src/opos/gpu_link_proto.py#L31-L44),
[gpu_link_proto.py L55-L57](../phone-service/src/opos/gpu_link_proto.py#L55-L57),
[gpu_link_proto.py L83-L143](../phone-service/src/opos/gpu_link_proto.py#L83-L143),
[gpu_link_proto.py L240-L269](../phone-service/src/opos/gpu_link_proto.py#L240-L269),
[gpu_link_proto.py L13](../phone-service/src/opos/gpu_link_proto.py#L13),
[gpu_link_proto.py L39](../phone-service/src/opos/gpu_link_proto.py#L39),
[gpu_link_proto.py L262-L264](../phone-service/src/opos/gpu_link_proto.py#L262-L264).

The Python link service stores one computer; the Java port must store records by the authenticated
`X-Link-Pc` ID (`pc_id(key)`) and refuse unknown IDs. Keep each computer's signing epoch, nonce set,
status, advertised models, leases, and lease history separate. Pass the authenticated ID through
work polls, advertisements, status checks, and answer posts; a request may read or change only that
computer's state. Forget follows `forget(expected_id)` for one ID and never resets another computer's
state. Refuse a new pairing record whose ID already exists. [gpu_link_proto.py L71-L73](../phone-service/src/opos/gpu_link_proto.py#L71-L73),
[gpu_link.py L248-L259](../phone-service/src/opos/gpu_link.py#L248-L259),
[gpu_link.py L390-L410](../phone-service/src/opos/gpu_link.py#L390-L410),
[gpu_link.py L645-L673](../phone-service/src/opos/gpu_link.py#L645-L673).

The Play UI obtains snapshots, sends questions, cancels, retries, and reads answers through the in-process
interface. It does not start the `8765` HTTP app API or issue a page token. The source app API shows the
snapshot and action contract to preserve, including request-ID reconciliation and answer-store behavior.
The Play UI shows a row for each paired computer, with its own status and **Forget this computer** action.
The owner selects a row before sending (preselected when only one computer is paired); bind the turn to
that row's `pc_id`. Only that computer can lease it, report its status, or post its text. Refuse those operations from another authenticated ID,
including after the selected computer is forgotten. Each row shows its pairing date beside the
reported name; never merge rows by name. The owner removes stale rows with Forget.
[link_api.py L344-L380](../phone-service/src/opos/link_api.py#L344-L380),
[link_api.py L618-L665](../phone-service/src/opos/link_api.py#L618-L665),
[phone-service/README.md L13-L20](../phone-service/README.md#L13-L20).

The app owns pairing state, so proposed **Allow this computer** and **Decline pairing**, plus **Allow pairing
again** and **Forget this computer**, call that state directly. The latter two match shipped strings; the
proposed labels replace ambiguous shipped approval and deferral labels. **Pair a computer** and **Cancel pairing
request** are Play actions; the cancellation is available even before a code appears. Put these phone labels,
the exact code label **Computer pairing code**, the visible instruction **Allow only if your computer shows
this same code.** beside the code and above **Allow this computer**, and TalkBack template
**Computer pairing code: %1$s. Compare this code with the code shown on the computer.** in `strings.xml`.
The computer chooses `L`, and so can an attacker. Show it only as **Name this computer reports: %1$s**, never as
a heading, a verified identity, or the button text. Test the case where the phone shows a code and the real
companion shows none: the visible instruction must be on screen and no trust is saved without both actions.
Annotate the six-digit code span with `TtsSpan.DigitsBuilder` so TalkBack reads
each digit separately, including leading zeros; keep the visual code zero-padded and test spoken output.
Format the code, IP literals and ports with `Locale.ROOT` (for example `String.format(Locale.ROOT, "%06d", code)`)
so locales with native digits still show the ASCII digits the computer shows.
[`TtsSpan.DigitsBuilder`](https://developer.android.com/reference/android/text/style/TtsSpan.DigitsBuilder)
is available on the app's supported API levels.

The Play flavor omits pairing-control key delivery and app-control proof. Those defend the separate sideload
app API; signed companion work messages remain. [Pairing prompts](../android/app/src/main/res/values/strings.xml#L46-L69),
[forgetting a computer](../android/app/src/main/res/values/strings.xml#L426-L428).
[app_control.py L2-L25](../phone-service/src/opos/app_control.py#L2-L25),
[link_api.py L583-L604](../phone-service/src/opos/link_api.py#L583-L604),
[SECURITY.md L19-L23](../SECURITY.md#L19-L23).
Keep internal terms such as flavor, lane, and `PC` out of shipped strings; use **computer** for any computer.

## Network transport and pairing

Owner decision (December 5, 2026): the phone keeps several paired computers. Each has its own pairing
record and shared key. Pairing another computer does not replace an existing pairing. **Forget this computer**
removes only the selected computer.

Owner decision (December 5, 2026, 9:02 AM PST): The phone keeps at most 16 paired computers. Once 16 are saved, a new pairing is refused until the owner uses "Forget this computer" on one. This limit is a product decision, not just a file-format constraint.

```mermaid
flowchart LR
  subgraph A[Android app]
    UI[Pair a computer window] --> LINK[In-app link service]
    KEY[Android Keystore TLS key] --> LINK
    LINK --> NSD[NsdManager]
  end
  LINK -->|Wi-Fi or USB tethering| TLS
  NSD -->|Discovery hint| DISC
  subgraph C[Computer companion]
    DISC[Discovery] --> TLS[TLS with candidate certificate pinned] --> HTTP[Signed HTTP]
  end
  HTTP --> MODEL[Local model server]
```

Bind separate TLS sockets only to eligible Wi-Fi and USB-tethering interface addresses: RFC1918 IPv4, IPv6
ULA, or interface-scoped link-local addresses on USB tethering. Never bind wildcards (`0.0.0.0`/`::`), cellular,
VPN, public IPv4, or globally routable IPv6; close and rebind on address changes. USB tethering needs no USB
debugging. Use fixed port `8767` and show bind collisions; show detected tether address/port in the UI.
USB tethering is not reported to apps as a `Network`, and `TetheringManager` and the tether-state broadcasts are
not public API. While the listener runs, the service therefore polls `NetworkInterface.getNetworkInterfaces()`
every two seconds (a design parameter, not a measurement) and on every Wi-Fi `NetworkCallback`. An interface
counts as USB tethering only when all of these hold:
- its name matches the USB tether allowlist `rndis<n>`, `usb<n>`, or `ncm<n>`;
- the sticky `ACTION_BATTERY_CHANGED` intent reports a wired plugged state: `BATTERY_PLUGGED_USB`, or
  `BATTERY_PLUGGED_AC`, because many phones report AC when a laptop supplies USB-C Power Delivery. Wireless
  and dock states do not count;
- it is up, is not on any `Network` the `ConnectivityManager` reports, and carries an eligible private or
  link-local address.

Every other downstream interface is rejected, including Bluetooth tethering (`bt-pan`), Ethernet tethering
(`eth<n>`), Wi-Fi hotspot interfaces, and any name not on the allowlist. A phone whose USB tether interface is
missing from the allowlist offers Wi-Fi only until the allowlist is extended from a matrix result. Record each
phone's interface name and charging state in the physical matrix, and bind, rebind, or close on each change.
If a real USB tether reports no wired plugged state, the matrix records it and that phone offers Wi-Fi only
until the rule changes.
The service owns one `_opos-gpulink._tcp` NSD registration. TXT contains only protocol
version and an instance ID regenerated per registration, never questions, answers, labels, keys, or pins.
`NsdManager` chooses the interfaces it advertises on, and the design does not assume it advertises on the
tether interface. On USB tethering the companion connects to its tether gateway address (the phone) or an
owner-typed address; NSD over tethering is an extra the matrix records, not a requirement.
`ConnectivityManager.NetworkCallback` and the interface poll drive withdrawal/re-registration; ignore late NSD
rename/unregister callbacks after stop. Registration failure is visible and retryable. NSD may rename a
conflicting service.

The companion treats every DNS-SD record as an untrusted hint: parse version and instance ID only, ignore all
other TXT keys, resolve SRV/A/AAAA, and refuse unspecified, multicast, loopback, public, and globally routable
addresses. Accept RFC1918 IPv4 or IPv6 ULA only on the local Wi-Fi/tether subnet; accept link-local only when
scoped to the USB-tether interface. List multiple responders for owner selection; never pick by name or instance
ID alone. No label or key is sent before owner selection. Tether gateway and owner-typed address fallbacks
follow the same address and pin rules; neither changes a pin. Test both fallbacks separately.

When no TLS key pair exists, generate EC P-256 in `AndroidKeyStore` with `PURPOSE_SIGN` and SHA-256 off the UI
thread; do not require StrongBox, per-use authentication, or unlocked-device-only access. Android creates its
self-signed certificate. Set its validity explicitly with `setCertificateNotBefore` at 1970-01-01 and
`setCertificateNotAfter` at 2099-12-31 UTC, so a wrong phone clock or a default end date never invalidates it in
practice. If key generation refuses that end date, retry once with 2049-12-31 UTC, the last date X.509
`UTCTime` encodes, and record which date each phone in the matrix accepted. The companion pins the leaf certificate's SHA-256 fingerprint and ignores its validity dates, so the
certificate never expires for pairing purposes. The phone never replaces its key on its own. If the Keystore
key is missing at start (data clear, reinstall, or Keystore loss), the phone creates a new key, drops every
pairing record, and shows **This phone has a new link key. Computers paired before must forget this phone
and pair again.** Data clear and reinstall also remove the records that would tell a first install apart, so
the notice is worded to be true on a first install too. It stays on the pairing screen until the next
successful pairing. Re-pairing then
needs a fresh code comparison, never silent pin rotation. Validate SAN/EKU compatibility, TLS 1.3 server use,
and the validity dates on physical phones. `SSLContext` uses `KeyManagerFactory`
over `AndroidKeyStore`, so the private key is never exported. Both ends require TLS 1.3; disable server 0-RTT.
Encrypt HMAC keys, pairing records, questions, and answers at rest with Android-Keystore-backed AEAD; protect
companion keys and pins with an OS credential-store-backed encrypted record and fail closed if unavailable.
Preserve `allowBackup=false` and the existing D2D extraction exclusions. Gate key generation, TLS handshake,
same certificate after restart, and locked handshake on physical minSdk 29 and the highest supported Android API level.
[AndroidManifest.xml L12-L21](../android/app/src/main/AndroidManifest.xml#L12-L21),
[data_extraction_rules.xml L1-L17](../android/app/src/main/res/xml/data_extraction_rules.xml#L1-L17),
[build.gradle L10-L18](../android/app/build.gradle#L10-L18).

### Owner-opened pairing

On an unlocked phone, **Pair a computer** opens a pairing window of design parameter
`PAIR_WINDOW_DURATION` and starts the service/listener if needed. The owner set `PAIR_WINDOW_DURATION` to
120 seconds on December 5, 2026. It is not a measured duration. Enrolment outside the window is refused
without spending a challenge unit.
Within each owner-opened window, `MAX_CHALLENGES_PER_WINDOW = 3` is a phone-wide cap across all peers and
interfaces. A Commit is **accepted** only when a window is open, the single pending slot is free, the unit
count is below the cap, and the Commit passes every length and label check. The phone charges one unit
atomically for each accepted Commit before issuing `Np`, even if the connection closes before delivery. No
duplicate, cancellation, or failed reveal refunds or resets a charged unit. An attempt that ends without
success frees the slot but not its unit, so the intended computer can retry within the same window until the
third charged challenge ends. There is no separate owner-decline budget: a displayed decline closes the window.
The reveal deadline is five seconds, absolute,
measured from `Np` issuance, and ends when a valid Reveal arrives; a displayed comparison and confirmation
remain bounded by the pairing-window deadline. This table is normative:

| Event | Unit charged | Connection | Slot | Window |
| --- | --- | --- | --- | --- |
| Commit outside an open window | No | Closed | Unchanged | Stays closed |
| Commit on a new connection while the slot is held | No | New connection closed | Unchanged | Open |
| Second Commit, identical or not, on the holding connection | Already charged | Holding connection closed (abort) | Freed | Open if units remain, else closed |
| Commit after three units are charged | No | Closed | Unchanged | Open until the current attempt ends |
| Malformed Commit (length or label) | No | Closed | Unchanged | Open |
| Accepted Commit | Yes, before `Np` | Open | Held | Open |
| Invalid Reveal, abort, disconnect, or missed reveal deadline | Already charged | Closed | Freed | Open if units remain, else closed |
| Bad confirmation tag or transcript mismatch after Reveal | Already charged | Closed | Freed | Open if units remain, else closed |
| **Codes do not match** on the computer | Already charged | Closed | Freed | Open if units remain, else closed |
| Displayed decline on the phone | Already charged | Closed | Freed | Closed |
| **Cancel pairing request** on the phone | Already charged if accepted | Closed | Freed | Closed |
| Both records saved (`phone-ready` sent) | Already charged | Closed after `phone-ready` verification | Freed | Closed |
| Window deadline | Unchanged | Pending attempt closed | Freed | Closed |

The single pending slot is visible on the phone even before Reveal. **Cancel pairing request** evicts a
candidate holding that slot, invalidates its request ID, destroys both endpoints' pending state, and closes
the window. The owner then uses **Allow pairing again** to open a fresh window for the intended computer.
No queued candidate is promoted automatically; replacement requires a fresh comparison and approval.
An unrevealed slot cannot survive its reveal deadline, and the owner can evict it without waiting. Test a
hostile client racing the intended companion and owner recovery through these actions. The sideload service
instead allows a pending enrolment and closes after refusals or expirations.
[gpu_link.py L520-L562](../phone-service/src/opos/gpu_link.py#L520-L562).

Network enrolment uses a Play-only version `play-pair-v1`; each flavor rejects the other's enrolment version.
The exchange uses commitment-based numeric comparison, analogous to Bluetooth LE Secure Connections numeric
comparison. On the selected TLS 1.3 connection, the companion sets `cert_fp` to the 32 raw bytes of
SHA-256 over the complete DER-encoded leaf certificate, not its text fingerprint. The phone computes the
same value from its serving certificate. Both pin that value and use the **same TLS connection** through
Commit, Reveal, Approval, and Confirm; any reconnect, certificate change, cancellation, or socket loss
destroys pending state on both sides. A later connection starts a separate attempt with fresh secrets and
owner action. For **every** candidate attempt, including after a certificate change, the companion generates
a fresh 32-byte shared key and 32-byte `Nc` with Python `secrets.token_bytes`; the phone generates a fresh
16-byte request ID and 32-byte `Np` with Android `SecureRandom`. No pending key crosses candidates.

All hash and confirmation-MAC input fields use `F(x) = u32be(byte_length(x)) || x`. The domain labels and
version are framed fields too. Let `V` be the ASCII bytes of `play-pair-v1`, `L` the UTF-8 bytes of the
computer label normalized to NFC, and `D(s)` the ASCII bytes of the stated domain label. Transmit `L` as
canonical NFC UTF-8 bytes and reject a different encoding of the displayed label. The companion
sends its label and `C = SHA-256(F(D("opos-play-pair-commit")) || F(V) || F(cert_fp) || F(key) || F(Nc) || F(L))`.
The phone freezes `(cert_fp, request ID, C, L, Np)` after charging the challenge cap, then sends the request
ID and `Np`. The companion freezes `(cert_fp, request ID, Np, L, C)` from the first valid challenge **before**
revealing `key` and `Nc`. The phone verifies `C` with its own `cert_fp`, then both compute
`H = SHA-256(F(D("opos-play-pair-code")) || F(V) || F(cert_fp) || F(key) || F(Nc) || F(Np) || F(L))`.
The displayed code is `uint64be(H[0:8]) mod 1,000,000`, formatted as exactly six decimal digits with leading
zeros. PR 3 freezes Java/Python vectors for the DER fingerprint, framing, NFC label, commitment, code hash,
leading-zero code, a code vector with `H[0] >= 0x80` (so Java must use `Long.remainderUnsigned`, not signed `%`),
all six confirmation tags, and wrong-length and bad-label rejections before either endpoint implements this exchange.

The phone rejects an altered reveal, label, request ID, or expired window. The companion rejects any changed
challenge, especially after Reveal. TLS over TCP already delivers each message once and in order, so there is
no application-level retransmission: any repeated, conflicting, late, or out-of-order message on the holding
connection is an abort under the table above. It never issues another `Np`, changes the code or request,
extends a deadline, or saves twice. Both endpoints erase pending secrets and
request state on owner decline, cancellation, failed reveal, window expiry, reconnect, listener stop, or
process restart. A displayed decline sends a `phone-declined` tag on the same connection when possible,
then closes it. The sideload code lacks this exchange and receives its enrolment key through the trusted
`adb shell -T nc` stdin channel, not the
USB-forwarded TCP connection used for other requests. [gpu_link_proto.py L65-L68](../phone-service/src/opos/gpu_link_proto.py#L65-L68),
[gpu_link_proto.py L303-L310](../phone-service/src/opos/gpu_link_proto.py#L303-L310),
[AdbBridge L725-L729](../companion/opos_gpu_link.py#L725-L729).

**Pairing messages on the wire.** The companion sends each step in its own HTTP/1.1 POST to
`/v1/play/enrol` with `Content-Type: application/octet-stream` on the holding TLS connection.
Each flavor refuses the other flavor's enrolment route. Sideload uses `/v1/enrol`. The enrolment
request body limit is 1,024 bytes. Request and response bodies use `F(V) || F(step) || F(field)...`,
where `V` is the ASCII string `play-pair-v1`, step names are ASCII, and each field uses the same
four-byte big-endian length prefix as the hash inputs. The companion sends `commit` (label of 1 to
64 bytes, 32-byte `C`), `reveal` (32-byte `key`, 32-byte `Nc`), `companion-confirm` (32-byte tag),
then `companion-saved` (32-byte tag). The phone replies to those requests in order with HTTP 200,
`Content-Length`, and a framed `challenge` (16-byte request ID, 32-byte `Np`),
`phone-approved` or `phone-declined` (32-byte tag), `phone-confirm` (32-byte tag), and
`phone-ready` (32-byte tag), respectively. Approval lets the exchange continue. Each step can occur
only once, and a request that arrives before the previous response is fully written closes the
connection. The listener checks each length prefix against its limit and the remaining body before
reading the field. It rejects a wrong version, unknown or out-of-order step, wrong field count or
size, and trailing bytes. A refusal closes the connection according to the table above. The Python
reference is `companion/gpu_link_network_mode.py` and `companion/gpu_link_play_pair.py`.

```mermaid
sequenceDiagram
  actor Owner
  participant Phone
  participant Companion
  Owner->>Phone: Pair a computer (open window)
  Owner->>Companion: select phone candidate
  Companion->>Phone: TLS 1.3, pin cert_fp for this connection
  Companion->>Phone: Commit C and computer label
  Phone->>Phone: charge cap, freeze request and Np
  Phone-->>Companion: request ID and Np
  Companion->>Companion: freeze challenge before Reveal
  Companion->>Phone: Reveal key and Nc on same TLS
  Phone->>Phone: check C, display request
  Phone-->>Owner: show six-digit code and computer label
  Companion-->>Owner: show six-digit code
  Owner->>Phone: compare codes, tap Allow this computer
  Owner->>Companion: confirm Codes match on this candidate
  Phone-->>Companion: phone-approved tag (provisional)
  Companion->>Phone: companion-confirm tag
  Phone-->>Companion: phone-confirm tag
  Companion->>Companion: save identity, pin, key, version
  Companion->>Phone: companion-saved tag
  Phone->>Phone: recheck unlocked and request ID, save record
  Phone-->>Companion: phone-ready tag
  Companion->>Companion: verify phone-ready, close pairing TLS, reload saved credentials
  Companion->>Phone: unsigned hello over fresh pinned TLS
  Phone-->>Companion: signing epoch
  Companion->>Phone: signed status readiness check over fresh pinned TLS
  Phone-->>Companion: signed ready status, work may start
```

**Allow this computer** is provisional until confirmation. At owner tap and again at durable approval commit,
require `!KeyguardManager.isKeyguardLocked() && !KeyguardManager.isDeviceLocked()` and the same displayed
request ID, including if the phone locked after rendering; reject obscured touches. A changed, locked, or
expired request fails closed. [Android distinguishes the showing keyguard from a device requiring
authentication](https://developer.android.com/reference/android/app/KeyguardManager). The companion's separate
local **Codes match** action confirms that the owner compared the two displayed codes. Enable it only while
that code is visible and bind it to its frozen
`(cert_fp, request ID, Np, L, C)` and the same TLS connection. Clear it on cancellation, expiry, disconnect,
or changed challenge; normal confirmation steps keep it bound to that attempt. A network `phone-approved` message
alone, even with a valid MAC from a candidate that learned the shared key, cannot trigger trust or work.

Both sides hold provisional state in memory until the phone's key-authenticated `phone-approved` and the
companion's local confirmation exist on the same pinned TLS connection. Each of the six confirmation messages
carries one 32-byte tag:

`T(step) = HMAC-SHA256(key, F(D("opos-play-pair-confirm")) || F(D(step)) || F(V) || F(cert_fp) || F(request_id) || F(C) || F(Nc) || F(Np) || F(L))`

`step` is exactly one of the ASCII strings `phone-approved`, `phone-declined`, `companion-confirm`,
`phone-confirm`, `companion-saved`, or `phone-ready`; the step string is the decision, so no other decision
field exists. `key` is the 32 raw key bytes. `request_id` (16 bytes), `C` (32 bytes), `Nc`, `Np`, and
`cert_fp` (32 bytes each) are framed as raw bytes in the MAC. The wire format above also uses raw
bytes for binary fields. Receivers compare tags in constant time and reject any mismatched transcript or tag.

Receivers reject, before any hashing, a `C`, `key`, `Nc`, `Np`, tag, or `cert_fp` that is not exactly 32 bytes
after decoding, a request ID that is not exactly 16 bytes, and an `L` that is empty, longer than 64 bytes, not
NFC, or contains a control, line-separator, or bidirectional-override character (Unicode categories Cc, Cf,
Zl, Zp). These rejections close the connection; the table above says whether a unit is charged. The phone applies
these categories with its own platform Unicode data and also rejects characters unassigned there. The
companion accepts only characters assigned in Unicode 3.2, which every supported Android version knows, so
no phone rejects a label an honest companion sends.

The owner may press **Codes match** on the computer before or after tapping **Allow this computer** on the
phone. Pressing it first latches the local confirmation in memory on the frozen attempt; it is not an
out-of-order message. The companion transmits `companion-confirm` only once both a verified `phone-approved`
and its latched local confirmation exist. A `phone-approved` that arrives first is held in memory on the
frozen attempt until the owner presses **Codes match** or the attempt ends; it never causes `companion-confirm`,
a save, or work by itself. **Codes do not match** on the computer cancels the attempt and
closes the connection. The companion then verifies `phone-confirm`,
then saves its record and sends `companion-saved`. The phone verifies that message, repeats the unlocked and
request checks at commit, saves its record, and sends `phone-ready`. Neither side saves before the two-way
confirmation MAC exchange. After verifying `phone-ready`, the companion closes the pairing connection.
Each honest endpoint must reload its own durable record. The companion verifies the saved pin on a fresh
TLS connection, obtains the epoch via unsigned hello, then completes a signed status exchange over another
fresh pinned TLS connection before work starts. The MAC checks key possession and transcript
agreement; it does not independently prove the other endpoint's disk state. A disconnect or partial save
leaves no usable trust until both records pass that work gate. A rogue
candidate knows the revealed key and can authenticate its own false `phone-approved`, so MACs cannot replace the
owner's code comparison and local companion action. Test forged `phone-approved` with the real phone never
approving or declining, and with the real phone declining: without a matching local confirmation on the
frozen candidate/request, neither case saves trust or grants work.

The companion atomically saves `(last phone instance ID, cert pin, shared key, pairing version)` keyed by the pin,
never by an `adb` serial. The phone keeps a separate record and shared key for each paired computer; saving
a new record never replaces another. Each side saves that pairing locally as one record. A crash before either
save clears pending state; a restart after both saves uses the pinned signed status gate for that computer.
A corrupt or one-sided record refuses signed work for that computer and requires owner recovery.
**Forget this computer** revokes and removes only the phone's record and key for the selected computer; companion Forget removes
its matching pin record. For a selected saved phone, a different certificate after reinstall,
data clear, or Keystore key loss is a mismatch: the companion refuses the changed pin, asks the owner to Forget and pair again, and
never silently re-pins. DNS-SD names, instance IDs, and addresses remain hints. The sideload store is keyed by
`adb` serial and stores only the key. [KeyStore L481-L526](../companion/opos_gpu_link.py#L481-L526),
[MainActivity.java L11633-L11712](../android/app/src/main/java/os/opos/launcher/MainActivity.java#L11633-L11712).

A middle machine must commit its phone-side input before seeing `Np`; under fresh independent inputs, an
undetected match is about one in a million **per challenge**, the mathematical bound of a six-digit code, not
a measurement. The aggregate challenge cap bounds pre-display trials, and a displayed decline closes the window. Neither
prevents sustained network denial of service. Matching codes
are not automatic approval: both local owner actions and the authenticated confirmation are required.
Obtain an external security review of the revised enrolment protocol before release.

### Listener and companion network mode

The listener has a bounded accept queue, capped concurrent TLS handshakes and pre-HTTP buffering, a per-peer
admission limit, one owner-evictable pending enrolment slot with the absolute reveal deadline, and an absolute
handshake deadline. It closes `accept()` and all active sockets on stop.

The listener drives an `SSLEngine` and closes the connection if raw bytes read from the peer before
the handshake finishes exceed `MAX_HANDSHAKE_BYTES`. The chosen default is 49,935 bytes,
`3 * (5 + 16384 + 256)`. RFC 8446 sections 5.1 and 5.2 define a 5-byte record header, a plaintext
record limit of 16,384 bytes, and up to 256 bytes of ciphertext expansion. The budget allows one
maximum-size record each for ClientHello, an optional compatibility ChangeCipherSpec, and the client
Finished. The server does not request a client certificate. After the handshake the transport reads
one TLS record at a time, and the existing HTTP limits apply to the plaintext.

Right after each `accept()` and before the TLS handshake, the listener checks the peer, and closes the
connection without reading from it if any check fails:
- **Subnet and scope.** The remote address must be inside the prefix of the interface that owns the socket's
  local address, using the prefix length from `NetworkInterface.getInterfaceAddresses()` whether or not the
  network announced the prefix as on-link. A link-local peer must have the same scope ID as the local
  address. Computers on another subnet of the same network, such as a separate wired VLAN, are therefore
  always refused.
- **Arrival interface.** Where the platform reports the interface a connection arrived on, it must be the
  interface that owns the local address. No public Android API on API 29 and later that this design found
  reports the arrival interface of an accepted TCP socket, so on those versions the overlap rule below carries this check. If a later
  API exposes one, use it in addition.
- **Overlapping subnets.** Binding to eligible addresses alone is not enough, because Linux accepts a packet
  for any local address whichever interface it arrives on, and a subnet check alone fails when subnets
  overlap (for example Wi-Fi `192.168.0.0/16` and Bluetooth tethering `192.168.44.0/24`). On every interface
  poll, if the prefix of any other up interface except loopback (USB, Bluetooth, Ethernet, or Wi-Fi hotspot
  tethering, cellular, or any unknown interface) overlaps the Wi-Fi prefix, the listener refuses all Wi-Fi connections, closes open
  Wi-Fi connections, and shows **Computer connections over Wi-Fi are off because this phone's Wi-Fi network
  overlaps a tethering network. Turn off hotspot, Bluetooth, or Ethernet tethering, or use USB tethering.**
  USB tethering connections are refused the same way if the USB prefix overlaps any other up interface.
  Accepting resumes on the next poll that finds no overlap.

A spoofed in-prefix source from another interface cannot finish the TCP handshake, because replies leave
through the owning interface. PR 5 host tests cover in-prefix, out-of-prefix, wrong-scope, IPv4-mapped IPv6,
and overlapping-prefix cases, including an overlap that appears while a connection is open. After the TLS
handshake, the request-line, header, body, deadline, and connection caps apply.
Require exactly one `Host` header: an IPv4 literal or bracketed IPv6 literal with an explicit port, matching
the socket's local bound address and port; verify link-local scope from the socket. Reject names, `.local`,
userinfo, malformed/duplicate Host, and all other destinations. Test stalled handshakes and a handshake flood.
[gpu_link_server.py L31-L38](../phone-service/src/opos/gpu_link_server.py#L31-L38),
[gpu_link_server.py L127-L150](../phone-service/src/opos/gpu_link_server.py#L127-L150),
[gpu_link_server.py L292-L309](../phone-service/src/opos/gpu_link_server.py#L292-L309).

The companion uses a packaged `zeroconf` Python dependency for DNS-SD on macOS, Windows, and Linux. Its
network path handles discovery/manual address, candidate TLS pairing, pinned reconnect, signed health checks,
and recovery with its own pin-key store. It never calls `adb`, creates a forward, invokes `am start`, or
delivers an app-control key; the Play app has none. Keep `AdbBridge` and its loopback checks unchanged.
After pairing, network `send()` uses pinned TLS and an IP-literal Host with port for signed work; candidate
enrolment uses its separate TLS path. Test end to end with `adb` absent and USB debugging unauthorized.
[opos_gpu_link.py L2293-L2384](../companion/opos_gpu_link.py#L2293-L2384),
[gpu_link_worker.py L107-L137](../companion/gpu_link_worker.py#L107-L137),
[gpu_link_worker.py L299-L360](../companion/gpu_link_worker.py#L299-L360).

The phone remains server because the worker polls `/v1/work?wait=0` and posts answer text. A computer server
would reverse that protocol direction. Wi-Fi client isolation can block peer traffic; USB tethering provides
another path. [gpu_link_worker.py L948-L951](../companion/gpu_link_worker.py#L948-L951).

### Service and network lifecycle

Visibility follows activity `onStart`/`onStop`, including multi-window; reject obscured touches on pairing
approval. The visible activity starts the `connectedDevice` service when pairing opens or before sending a turn.
The Play manifest declares `FOREGROUND_SERVICE_CONNECTED_DEVICE`, the `connectedDevice` service type,
`ACCESS_NETWORK_STATE` (for `ConnectivityManager` callbacks), and `CHANGE_WIFI_MULTICAST_STATE`, which [Android lists as a qualifying prerequisite](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device).
The service calls `startForeground` while foreground-start eligible, before the turn is sent. If that fails,
the listener stays closed, the turn is not sent, and the UI says **The computer link could not start. Keep
this app open and try again.** with a **Try again** action that repeats the start from the visible activity.
Put that message in `strings.xml`.
The notification title/body are **Computer link** / **The computer link is active.**; no pairing code appears in
any notification. Notification permission denial and foreground-service eligibility are tested separately. The current service
silently catches startup failure. [LinkWatcherService.java L54-L60](../android/app/src/main/java/os/opos/launcher/LinkWatcherService.java#L54-L60),
[AndroidManifest.xml L6-L10](../android/app/src/main/AndroidManifest.xml#L6-L10).

| Transition | Required result |
| --- | --- |
| Pairing window, then background | Already-started service keeps listener/NSD until the window expires; Allow still requires the unlocked, current prompt. |
| Send, then background | Service is already foreground; queued and leased turns remain in flight, so listener and NSD stay active. |
| Screen off / Doze | Use timeout-bounded partial WakeLock and WifiLock during a leased turn; release on lease expiry, disconnect, or stop. Network may suspend, so pause and resume like a cable pull when connectivity returns; not verified device behavior. |
| Process death | No automatic background restart: Android 12 and later generally refuse `startForeground` from the background. On the next visible launch, reload persisted turn state, create a fresh signing epoch for each paired computer, and require each paired companion to re-hello. Never accept old-epoch replay. |
| Force stop | No automatic service/listener restart; paused turn waits for owner to reopen the app. |
| Forget during a turn | Remove only that computer's record and key, stop accepting its work or text, mark its turn interrupted, and require re-pairing before retry. Other paired computers remain available. |
| Listener stop | Close sockets and unfinished handshakes, unregister NSD, ignore late callbacks, invalidate pairing window; if a turn caused stop, mark it paused. |

The listener and NSD remain active only while the app is visible, an owner-opened pairing window is active,
or a paired computer has a queued or leased turn; otherwise stop them. Generate a fresh random 16-byte signing
epoch for each computer on every process/service start and on that computer's nonce-set reset; never
persist an epoch across a cleared nonce set. One computer's rollover never changes another's epoch.
Play `GET /v1/hello` carries that computer's 16-hex `X-Link-Pc` ID without a request MAC over pinned TLS.
The ID is an unauthenticated lookup hint: return only that record's current epoch without resetting its
nonce set or other state, and give an unknown ID an empty unsigned `401`. The companion
must confirm the returned epoch with a signed status exchange before work resumes.
Over already pinned TLS only, an empty unsigned `401` with no reply MAC may trigger unsigned re-hello, then
signed status confirmation and a retry with a fresh nonce; it never changes the pin, key, or pairing version.
[gpu_link.py L390-L410](../phone-service/src/opos/gpu_link.py#L390-L410).

### Android network policy

The configured target is API 36 with `INTERNET`. Test the Android 16 local-network opt-in denial path;
for a target-37 migration, verify and implement the applicable `ACCESS_LOCAL_NETWORK` runtime rule. Verify any
separate Play Console declaration rather than assuming it. Verify
[Android local-network guidance](https://developer.android.com/privacy-and-security/local-network-permission)
and applicable Console requirements; test permission denial, revocation, discovery, and listener acceptance
on the target build. Local source establishes the configured SDK and manifest, not external policy.
[build.gradle L10-L18](../android/app/build.gradle#L10-L18),
[AndroidManifest.xml L6](../android/app/src/main/AndroidManifest.xml#L6).

The Play transform removes the `127.0.0.1` cleartext `domain-config` from `network_security_config.xml`.
With no phone lane, Rewrite, or loopback app API in Play, cleartext is disabled for every destination.
Keep the companion pairing client pinned to its selected certificate. The owner chose a share-sheet email for
reports (see Play scope and compliance). The source base config has empty trust anchors. If policy review
rejects the email handoff and a developer HTTPS report endpoint replaces it, the Play transform adds a `domain-config` with `src="system"` trust anchors
for the selected report host, and its separate outbound client uses the platform trust store. The companion
link keeps its explicit certificate pin. [Android network security configuration](https://developer.android.com/privacy-and-security/security-config)
defines per-domain trust rules. A share-sheet report uses the selected email app instead and needs no
app-owned report connection. The
**Privacy policy** link opens in the system browser, not an in-app WebView.
[network_security_config.xml L1-L10](../android/app/src/main/res/xml/network_security_config.xml#L1-L10).

## Play scope and compliance

The Play flavor exposes the computer lane only. The phone lane needs a phone-local model server supplied
through `--phone-url`; Rewrite calls `127.0.0.1:8080`. The Play UI hides both phone-lane and Rewrite
controls until an on-device runtime is chosen in a separate decision.
[phone-service/README.md L22-L30](../phone-service/README.md#L22-L30),
[RewriteModel.java L8-L11](../android/app/src/main/java/os/opos/launcher/RewriteModel.java#L8-L11).
The phone empty state says **To answer questions, set up the OPOS GPU Link companion on your computer, then
pair this phone.** Add **Open computer setup guide** as a system-browser link to a published, stable HTTPS
guide for the Play network companion and computer model setup. The [sideload companion guide](../companion/SETUP.md)
requires `adb` and is not the Play onboarding path. Play Console App Access instructions must provide that
working guide, reviewer setup, and steps to get an answer. If that path cannot be reviewed, hold submission.

The phone shows **A computer is requesting pairing.** and **Cancel pairing request** for an unrevealed
candidate holding the slot; after cancellation it shows **Allow pairing again** to open a fresh window.
For listener failures and recovery, phone copy is **The computer link cannot use port 8767. Close other apps
that connect computers to this phone, then try again.**, **Wi-Fi address: %1$s, port %2$s.**,
**USB tethering address: %1$s, port %2$s.**, **Computer discovery could not start. Use the address shown here
or try again.** with **Try discovery again**, **Unlock this phone, then tap Allow pairing again.**, and **Pairing
request expired. Allow pairing again.** Show the bound Wi-Fi address/port when discovery fails. Format
`%1$s` as the detected IP literal, including brackets for IPv6, and pass `%2$s` as the port formatted with
`Locale.ROOT`, so the phone always shows the ASCII digits the computer expects. Put all phone copy, including notification,
report, and accessibility text, in `strings.xml`.

The computer companion shows **Enter the IP address and port shown on your phone** for manual connection,
**This Wi-Fi network may block device connections, or this computer may be on a different subnet from the
phone. Try USB tethering.** when peer traffic fails, and the
local confirmation actions **Codes match** and **Codes do not match** for the frozen candidate/request. On a saved pin mismatch it says
**The phone certificate changed. If GPU Link was reinstalled or its data cleared on the phone, or the phone
shows "This phone has a new link key", Forget this pairing and pair again. Otherwise, do not pair again.** It also says **A changed certificate can mean someone is
intercepting the connection.** These
computer strings belong to the companion, not Android `strings.xml`.

Owner decision (December 5, 2026): answer reports go to a developer email through the Android share sheet,
with no server and no account. Set the build constant `ReportEmail.DEVELOPER_EMAIL` to
`jlcalata@me.com` (owner update, December 21, 2026). Use this address as the Play developer contact and privacy policy contact email. #336
implements this. The **Report** action
saves a report on the phone and hides that answer. Each emailed report contains exactly the saved answer text (up to
4,000 characters), the model name shown on the answer, the owner-selected reason, an optional note of up to 500
characters, and the report date and time. It includes no question, other answers, keys, device identifiers,
network addresses, or logs. Before the email app opens, a confirmation names the address and the fields, and
says the developer also receives the sender's email address and possibly their name. The email draft is the
full preview. The UI never says a report was delivered.

Play asks for reporting "without needing to exit the app", and an email
handoff leaves the app. Whether a share-sheet handoff meets that requirement needs owner and policy review
before submission; if it does not, an in-app HTTPS endpoint (described under Android network policy) replaces it.
Update Data safety for the chosen path (#343). Review AI-generated-content safeguards beyond the report action.

### Submission gate

Every applicable item must exist in the **exact signed revision uploaded**; separate pull requests may land
alongside implementation but do not satisfy this gate until integrated:

- Functional in-app reporting, developer delivery, owner consent/preview, and AI-content safeguards review.
- In-app **Privacy policy** [link](https://louiscalata.github.io/opos-gpu-link/privacy.html) and Data safety answers
  checked against actual collection, storage, transfer, and report delivery in that revision.
- Play App Bundle and Google Play App Signing identity inspected; install/update check completed.
- `connectedDevice` declaration, qualifying permission, foreground startup/failure behavior, and removal of
  Play `BOOT_COMPLETED` startup and `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` verified in the package and on device.
  Runtime prerequisites alone do not prove Play policy eligibility; resolve Console review for Wi-Fi/tether
  use or redesign the service before submission. [AndroidManifest.xml L44-L55](../android/app/src/main/AndroidManifest.xml#L44-L55),
  [BootReceiver.java L7-L13](../android/app/src/main/java/os/opos/launcher/BootReceiver.java#L7-L13).
- Unlocked, current-request approval enforced; remove Play `showWhenLocked`/`turnScreenOn` and pairing code
  from all notifications. [AndroidManifest.xml L35-L43](../android/app/src/main/AndroidManifest.xml#L35-L43),
  [LinkWatcherService.java L210-L238](../android/app/src/main/java/os/opos/launcher/LinkWatcherService.java#L210-L238).
- Applicable platform and Play Console requirements independently checked for the submitted target; physical
  matrix below and external pairing-protocol security review passed before submission.
- Upload the exact signed revision to Play Internal Testing; inspect Play re-signing, FGS review readiness,
  Data safety, functional report delivery, and reviewer onboarding before release.

## Rollout and evidence

| PR | Change | Host evidence before review |
| --- | --- | --- |
| 1 | This design and its documentation link. | Check citations, scope, two diagrams, and Markdown structure. |
| 2 | Flavor split and App Bundle script. | Build both artifacts in CI with throwaway signing keys; inspect manifests, classes, release flags, R8 mapping, bundle, signatures, and Gradle/script parity. Keep the upload key outside CI. |
| 3 | Play enrolment protocol revision, Python reference vector generator, vectors, then Java signed-protocol port. | Freeze DER fingerprint, 32-byte nonces, NFC label, length framing, commitment, code hash, leading-zero code, an `H[0] >= 0x80` code, all six confirmation tags, wrong-length and bad-label rejections, a hello-with-ID vector, and `PROTO = 2` vectors before PR 4; reject cross-flavor enrolment and model-route requests. |
| 4 | In-app link service and answer store. | Host tests for several paired computers with separate records and keys, duplicate-ID refusal, new pairing without replacement, per-computer Forget, Keystore loss dropping all records, leases, `g1`–`g3` work/status, refused model/range, signed replies, answer store, and direct UI actions. Prove computer B cannot fetch or change A's turn, status, or answer, including after A is forgotten; B's nonce rollover must leave A's epoch unchanged. Test both computers reconnecting and re-helloing independently, including that A's hello returns A's epoch after B rolls over. |
| 5 | Keystore TLS listener and NSD. | Host address/Host/admission/race tests, TLS 1.2/0-RTT rejection, plus the early physical TLS gate below. |
| 6 | Companion network orchestration. | Send the computer ID on unsigned Play hello; test DNS-SD filtering/multiple responders on all three OSes, pinned single-connection confirmation, rogue `phone-approved` without real-phone approval, atomic saves, and an ADB-absent end-to-end run. |
| 7 | Play UI scope and direct pairing actions. | Host tests for hidden phone/Rewrite controls, several saved computer rows, two-sided owner confirmation, unlocked approval, pending-slot cancellation, selected-computer Forget, request-ID reconciliation, and six spoken code digits. |
| 8+ | Separate scoped compliance and review-access PRs. | Verify each submitted feature, privacy/Data safety, reporting, FGS policy, and Internal Testing gate. |

Host tests establish code behavior and packaged configuration, not native behavior or Play acceptance. The
existing two-phone claim covers simulation only. [README.md L112](../README.md#L112).

### Physical and adversarial matrix

Each row is a required pass criterion; all are **NOT RUN**. In the table, “highest supported” means the
greatest publicly released Android API level supported by the Play build; include it in the physical
qualification fleet and record its API level and OS build. Test on physical API 29, Android 14, and that level;
the supported companion systems are macOS, Windows, and Linux. [build.gradle L10-L18](../android/app/build.gradle#L10-L18),
[README.md L82](../README.md#L82).

| Device / OS combination | Pass criterion | Status |
| --- | --- | --- |
| API 29 and highest supported phones | Generate Keystore key; certificate dates are 1970-01-01 to 2099-12-31 UTC; TLS 1.3 handshake succeeds while locked; fingerprint survives app/service restart; after data clear the new-key notice shows until the next pairing and all old pairing records are gone; record which certificate end date the phone accepted; TLS 1.2 and 0-RTT are refused. | NOT RUN |
| Android 14/15/16 and highest supported phones | `connectedDevice` prerequisite and foreground start succeed from visible activity; notification denial is handled; failed `startForeground` sends no turn and shows the link error. | NOT RUN |
| API 29, Android 14, highest supported × macOS, Windows, Linux on Wi-Fi | Owner-opened window, comparison, pinned reconnect, signed question/status/text and answer succeed on dual-stack private Wi-Fi and on IPv6-only Wi-Fi that assigns ULA addresses (global and Wi-Fi link-local addresses are not eligible, so IPv6-only Wi-Fi without ULA is out of scope) without USB debugging; cellular/VPN/public IPv6 cannot reach listener. | NOT RUN |
| API 29, Android 14, highest supported × macOS, Windows, Linux on USB tether | With Developer Options disabled, IPv4/IPv6 where offered, the gateway address and an owner-typed address each reach the same pinned service and answer exchange. Record the tether interface name, the USB charging state, and whether NSD discovery worked over tethering; NSD is not a pass condition. | NOT RUN |
| API 29, Android 14, highest supported phones with Bluetooth, Ethernet, and Wi-Fi hotspot tethering | The listener never binds those interfaces and no answer exchange reaches it through them; the UI shows no tether address for them. | NOT RUN |
| Android 14 and highest supported phones with a tethering subnet that overlaps the Wi-Fi subnet | Wi-Fi connections are refused and open ones closed while the overlap lasts, the overlap message shows, and accepting resumes once tethering stops. | NOT RUN |
| Android 14 and highest supported on client-isolated Wi-Fi | Discovery or connection failure is shown; no key or answer leaks, and owner-typed/tether fallback never replaces pin. | NOT RUN |
| Target-36 local-network opt-in and target-37 candidate on highest supported phone | Denial and revocation stop discovery/listener acceptance; grant restores only eligible operation. | NOT RUN |
| API 29, Android 14, highest supported phones in multi-window/cover mode | Lock after prompt render or change current request before Allow; both swipe-only and secure locks fail at durable commit; obscured taps fail; `onStart`/`onStop` visibility works; TalkBack speaks all six digits, including leading zeros, at 1.5 font scale and controls meet 48dp. | NOT RUN |
| Android 14 phone with hostile LAN client and local app | Outside-window enrolment spends no challenge unit; each accepted Commit across peers consumes one of three challenge units before `Np`, even if it aborts, has an invalid reveal, or times out; after a first or second failed attempt the intended companion retries in the same window, and the window closes once the third charged attempt ends; a Commit on a new connection while the slot is held is refused without a charge, and a second Commit on the holding connection aborts that attempt; the owner cancels an unrevealed slot and opens a fresh window; NotificationListener sees no code; an unpaired app reads no question/answer. | NOT RUN |
| Android 14 phone with active middle machine | Certificate substitution or reconnect between Commit, Reveal, Approval, and Confirm clears both pending states; altered challenges and repeated messages abort the attempt and cannot change `Np`, code, deadline, or pin; pre-display trials cannot exceed three per window; an aborted or invalid reveal closes the connection and frees the slot without a refund, and the window closes after the third charged attempt. | NOT RUN |
| Android 14 phone and macOS/Windows/Linux companion with rogue endpoint | A forged `phone-approved` while the real phone has never approved or has declined cannot cause companion trust or work without local **Codes match** on the frozen candidate/request; stale confirmation for another candidate, altered confirmation MACs, and one-sided saves fail closed. | NOT RUN |
| Android 14 phone, rogue and multiple NSD responders | Reject loopback/public/link-local-off-tether/malformed TXT; spoofed instance ID cannot change pin; each certificate needs fresh key and owner selection. | NOT RUN |
| API 29 and highest supported phones under stalled/flooded TLS | Accept queue, per-peer slots, handshake count/buffer/deadline stay bounded; stop closes accept and active sockets. | NOT RUN |
| Android 14/15/16 and highest supported phones, screen off/Doze | Multi-minute turn and background service race release bounded WakeLock/WifiLock; suspended turn resumes without duplicate work. | NOT RUN |
| Android 14 and highest supported phones, process death/force stop | Fresh epoch and pinned-TLS-only unsigned `401` renewal require re-hello and signed confirmation; replay fails across restart and nonce rollover; force stop waits for owner reopen. | NOT RUN |
| Android 14 phone, Wi-Fi roam/IP change, USB switch, Forget or stop during turn | Interface change withdraws/re-registers NSD and listener; Forget removes only the selected computer and interrupts its turn while other paired computers remain; stop closes sockets and ignores late callbacks. | NOT RUN |
| Android 14 phone with several paired computers | Each computer has its own saved row, record, key, and signed status gate; pairing another preserves existing pairings; Forget removes only the selected computer and the others still answer; Keystore loss removes all records. | NOT RUN |
| Android 14 phone and macOS/Windows/Linux store failures | Encrypted key/answer/pin storage, backup and D2D exclusions hold; crash/corrupt save yields no partial trust; changed pin requires Forget and re-pair. | NOT RUN |
| Play-signed install/update on API 29 and highest supported phones | Inspect package, Play re-signing and lineage; check existing debug-signed sideload install incompatibility, migration choice, and Play update behavior. | NOT RUN |
| API 29 and highest supported phones × macOS/Windows/Linux | End-to-end answer succeeds with `adb` absent from `PATH` and USB debugging unauthorized. | NOT RUN |

The existing protocol rejects repeated nonces and rotates each computer's epoch at `NONCES_PER_PC = 4096`; the Java port
must preserve that bounded behavior. [gpu_link_proto.py L17-L29](../phone-service/src/opos/gpu_link_proto.py#L17-L29),
[gpu_link.py L390-L410](../phone-service/src/opos/gpu_link.py#L390-L410). A compromised phone and radio
jamming remain outside the pairing boundary; TLS and request limits do not prevent them.
