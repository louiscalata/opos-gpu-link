# Wireless mode (preview, in development)

Run the companion with `--wireless --wireless-interface NAME --server URL --model MODEL` on macOS or Linux. Choose the computer's Wi-Fi interface. Linux needs the `ip` command. Wireless is off by default. The terminal shows the listener address and the companion certificate fingerprint. Use `--wireless-port` to override port 47867.

The listener binds one RFC1918 IPv4 or unique-local IPv6 address on that interface. It refuses peers outside the selected subnet before TLS and waits for an eligible address if the interface disappears or its subnet overlaps another active interface. The discovery hint is `_opos-gpulink-pc._tcp` with only `v=2` in TXT. The companion restarts the advertisement when the binding changes. It uses `/usr/bin/dns-sd -R` on macOS and `avahi-publish -s` when available on Linux. Manual entry uses the address and port shown in the terminal.

The phone dials the companion using TLS 1.3. The phone checks the companion's SHA-256 leaf fingerprint, rendered as lowercase hexadecimal. The companion requests a client certificate and checks the exact enrolled leaf and fingerprint before dispatching a worker. TLS session tickets are disabled. The listener uses Python's TLS support with exact trust-anchor matching. The companion generates its self-signed identity using `openssl` and keeps it in owner-only files in the companion state directory. The wireless pairing store uses a separate directory with owner-only records.

The companion remains the HTTP client on that socket. It sends sequential, signed work and text exchanges using the existing protocol, nonces and phone signing epoch. Requests use HTTP/1.1 with the companion listener's literal address and port as the Host. Responses use persistent HTTP/1.1 and Content-Length framing. An empty 204 can omit Content-Length. Each connection from an enrolled phone advances a separate, in-memory session epoch for that phone. A new connection closes the old socket and invalidates its pending replies. An interrupted lease is held for explicit Retry. The phone keeps acknowledged text and must issue a fresh lease for the retry.

The listener has an enrolment callback that is closed by default. The phone client and owner-approved enrolment flow are in development. The preview CLI serves the primary model from existing wireless pairing records.

Physical Wi-Fi behavior, latency and power are **Not measured**.
