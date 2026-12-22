# Sync GPU Link drafts

Edit the cited value in [gpu-link-facts.json](facts/gpu-link-facts.json). Update its source citation if the evidence changed. Citations to the build receipt and the FINALPASS, FINAL3, FINAL4, FINAL5, RECAP4, FLIPFIN and FLIPVERIFY evidence refer to review inputs kept outside the repository.

Run `python3 tools/sync_facts.py check` from the checkout. Update the README, docs and Pages copy named in any errors. Each fact has a regular expression for the pages that cover it. `{value}` inserts the literal fact and named placeholders insert related facts. Add a rule when another page repeats the same claim.

Run `python3 tools/sync_facts.py render-studio` to refresh the studio Markdown. Edit the `.md.in` template for copy changes and keep the handoff table aligned with the live page.

The full check reads the sibling `FINALPASS-release-body.md`. Use `--release-body PATH` if it lives elsewhere. CI uses `check --repo-only` because the release proposal lives outside the checkout.

## Build and capture references

The signed APK tested on Flip6 main came from `67d885552174ac0dcc277a5d828af23b350d7d82`. Its receipt records SHA-256 `82df76d2b66566fe348a9abdb71ed0cc46b71e7afc3b62fee4978837946c1dad`. The Dark captures show that build. The earlier Light captures show `d2efd27`.

## Before publishing

- Run the full facts check, `python3 site/check.py`, and review the three drafts together.
- After the owner enables **Settings → Security → Advanced Security → Private vulnerability reporting** and verifies the form, set `security_status.value` to `enabled` in the facts file. In the opening paragraph of `SECURITY.md` and the “Report a vulnerability” section of `site/security.html`, replace the disabled notice and public issue instructions with “Report vulnerabilities privately through GitHub security advisories.” Link “GitHub security advisories” to the repository’s advisory form. Point the Security report contact link in `.github/ISSUE_TEMPLATE/config.yml` at that form and replace its disabled notice with the same sentence. Render the studio draft again. The README and contributing guide already link to the policy.
- Apply the studio copy and assets by hand. Check image alt text and SVG support.
- Apply the release body and GitHub About copy by hand. Keep the historical tag and its assets intact.

Check the rendered site in Google Chrome for overlapping or overflowing text, horizontal scroll, diagram label fit, broken assets, and script errors. The check covers five widths in Light, Dark, standard, and Reader modes, plus text overlap and overflow in print. Run `npm ci --ignore-scripts` in `tools/site-layout`, then run `node tools/site-layout/check.js` from the checkout root. CI also runs the checker with `--large-text` to check standard Light mode at 375 and 1280 px with the root text size doubled. Layout findings normally must reproduce for the same element in a fresh browser context to fail the check. Changes to text or to matching elements between loads can turn a finding into a warning. If a font error prevents one layout measurement, findings from the other are retained. Add `--evidence DIR` to save screenshot crops for confirmed findings.

See [the layout checker’s opening comment](../tools/site-layout/check.js#L7) for its SVG box matching rules and other coverage limits.

## GitHub copy and artwork

**About** — Compare answers from a local phone model and an optional computer model over USB-C.

**Website** — https://louiscalata.github.io/opos-gpu-link/

**Topics** — `android`, `local-ai`, `on-device-ai`, `llama-cpp`, `usb-c`, `adb`, `edge-inference`, `old-phone-os`

**Two-Part Check branding** — [Light README banner](banner-light.svg), [dark README banner](banner-dark.svg) and [1280 × 640 social preview](social-preview.png). Use the same wordmark and split check for Pages and GitHub artwork.

**Historical release title** — OPOS GPU Link v0.1.0-demo (historical debug prerelease)

> Historical debug-signed prerelease, published 26 November 2026. Both APKs predate the current scoreboard. Use r23k for the later of the two APKs in this release, or [build the current scoreboard from source](https://louiscalata.github.io/opos-gpu-link/getting-started.html).
>
> Ask on Android and compare an answer from the local phone model with an answer from your computer’s GPU over USB-C. If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available.
>
> The companion uses Android SDK Platform-Tools and a local llama.cpp runtime. Compare the six-digit pairing codes and tap Allow on the phone. Check downloads against the release’s SHA256SUMS file. The project source is Apache-2.0 and bundled components have [their own terms](https://github.com/louiscalata/opos-gpu-link/blob/v0.1.0-demo/THIRD_PARTY.md).

Keep the historical tag, prerelease flag, both APKs, computer bundles and checksums. The [next release draft](RELEASE-NOTES-NEXT.md) is separate from the historical release.
