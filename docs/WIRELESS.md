# Wireless mode

Run the companion with `--wireless --wireless-interface NAME --server URL --model MODEL` on macOS or Linux. Choose the computer's Wi-Fi interface. Linux needs the `ip` command. Wireless is off by default. The terminal shows the listener address and the companion certificate fingerprint. Use `--wireless-port` to override port 47867.

The listener binds one RFC1918 IPv4 or unique-local IPv6 address on that interface. It refuses peers outside the selected subnet before TLS and waits for an eligible address if the interface disappears or its subnet overlaps another active interface. The discovery hint is `_opos-gpulink-pc._tcp` with only `v=2` in TXT. The companion restarts the advertisement when the binding changes. It uses `/usr/bin/dns-sd -R` on macOS and `avahi-publish -s` when available on Linux. Manual entry uses the address and port shown in the terminal.

## Pair a USB-paired phone over Wi-Fi

Run `--wireless-pair --wireless-interface NAME --serial SERIAL` with the USB serial you previously paired. The companion reads that saved USB pairing through the existing store. The phone can be unplugged. This command runs one pairing window and exits. If the port is occupied, stop the listener first or use a different `--wireless-port` for pairing.

On Android, open Settings and turn on **Wireless (preview)**, then scan the terminal QR code with the phone unlocked. Compare the code on both screens and approve on both. In Settings, **Forget wireless computer** removes the saved peer from the phone. Use the companion's forget command to revoke its copy of the pairing. The short hexadecimal fingerprint prefix is for comparison. Manual entry requires the full fingerprint for TLS verification. The QR contains the ASCII link `opos-gpulink://pair?v=1&h=<address>&p=<port>&fp=<fingerprint>&c=<challenge>&e=<expiry>`. The fingerprint is the SHA-256 of the companion's DER leaf certificate. The challenge is 16 random bytes. Both fields use base64url without padding. The expiry is Unix seconds. IPv6 literals in the `h` query field are unbracketed and have no zone ID.

The companion generates a self-signed identity using `openssl` and keeps it in owner-only files in the companion state directory. Pairing control lines are ASCII with a single LF terminator. The phone dials the selected address, and the exchange runs in this order.

1. In pairing mode only, before TLS, the phone sends `OPOS-WL-CERT 1 <length>\n` followed by exactly that many bytes of its DER leaf certificate. The length is canonical decimal and the cap is 16 KiB. Python's TLS server uses these public bytes as a trust anchor for this connection only, then requires the exact leaf and proof of its private key in the TLS 1.3 handshake. The phone verifies the companion's full fingerprint against the link before sending the challenge. TLS tickets are disabled.
2. The phone sends `OPOS-WL-ENROL 1 <challenge>\n` over TLS. The companion compares it in constant time. The 120-second window closes after three bad challenge attempts. A correct challenge consumes the window even if the later USB proof or comparison fails.
3. The companion sends the existing unsigned HTTP `GET /v1/hello` to learn the phone's signing epoch, then sends a signed `POST /v1/status` with no lease. It requires a valid signed protocol-v2 status success using the selected USB pairing key. This exchange acquires no work lease.
4. The companion sends `OPOS-WL-CODE 1\n` and shows a six-digit comparison code in its `[y/N]` prompt. The phone derives its code locally from the same inputs. The digest is HMAC-SHA256 with the raw challenge as the key. Its message is the concatenation of the framed ASCII domain `opos-gpulink-wireless-code-v1`, the raw 32-byte companion fingerprint and the raw 32-byte phone fingerprint, in that order. Each frame is a four-byte big-endian byte count followed by its bytes. The code uses Play pairing's display rule, the first eight digest bytes interpreted as an unsigned big-endian integer modulo 1,000,000 and zero-padded to six digits.
5. Compare the two displays before approving. The phone sends `OPOS-WL-CONFIRM 1 yes\n` for approval or `OPOS-WL-CONFIRM 1 no\n` for rejection or a mismatch. The computer accepts `y`. Approval on both sides before expiry saves the exact leaf and its USB pairing identity in the separate owner-only wireless store, which protects the key already used to sign USB work. The companion closes the connection when the attempt ends.

Use `--wireless-list` to list full lowercase hexadecimal phone certificate fingerprints. Use `--wireless-forget PHONE` with one of those fingerprints to revoke that pairing. The running listener retires the live socket when it next checks the store. USB pairing records are independent of wireless revocation.

## Connect a paired phone

The phone starts TLS 1.3 immediately, verifies the pinned companion leaf, and presents its client certificate. The companion checks the exact enrolled leaf and fingerprint. The phone sends `OPOS-WL-SESSION 1\n` over TLS before the companion dispatches a worker.

The companion remains the HTTP client on that socket. It sends sequential, signed work and text exchanges using the existing protocol, nonces and phone signing epoch. Requests use HTTP/1.1 with the companion listener's literal address and port as the Host. Responses use persistent HTTP/1.1 and Content-Length framing. An empty 204 can omit Content-Length. Each connection from an enrolled phone advances a separate, in-memory session epoch for that phone. A new connection closes the old socket and invalidates its pending replies. Wireless uses the signed work poll `/v1/work?wait=0&waiting=1`. The phone offers only waiting answers on this poll. Active and paused answers are held without refreshing their leases. The interrupted answer keeps its acknowledged text. Retry on the phone queues a new answer and the phone issues a new lease. The phone service must support the waiting-only poll.

Physical Wi-Fi behavior, latency and power are **Not measured**.

## Open questions

- Cable-free first pairing is outside wireless v1. The Play flavor has its own first-pairing flow.
- The Android app accepts QR links. The parser supports the printed fields, and a manual-entry screen remains open.
- The pairing protocol closes after the phone sends approval. A subsequent pinned session shows that the companion accepted the enrolment.
- The shared phone-service status does not identify the transport that produced it. Simultaneous USB and Wi-Fi priority and interrupted-lease behavior need a device check.
