# Sync GPU Link drafts

Edit the cited value in [gpu-link-facts.json](facts/gpu-link-facts.json). Update its source citation if the evidence changed. Citations to the two FINALPASS files refer to review inputs kept outside the repository.

Run `python3 tools/sync_facts.py check` from the checkout. Update the README, docs and Pages copy named in any errors. Each fact has a regular expression for the pages that cover it. `{value}` inserts the literal fact and named placeholders insert related facts. Add a rule when another page repeats the same claim.

Run `python3 tools/sync_facts.py render-studio` to refresh the studio Markdown. Edit the `.md.in` template for copy changes and keep the handoff table aligned with the live page.

The full check reads the sibling `FINALPASS-release-body.md`. Use `--release-body PATH` if it lives elsewhere. CI uses `check --repo-only` because the release proposal lives outside the checkout.

## Before publishing

- Run the full facts check, `python3 site/check.py`, and review the three drafts together.
- After the owner enables **Settings → Security → Advanced Security → Private vulnerability reporting** and verifies the form, set `security_status.value` to `enabled` in the facts file. In the opening paragraph of `SECURITY.md` and the “Report a vulnerability” section of `site/security.html`, replace the disabled notice and public issue instructions with “Report vulnerabilities privately through GitHub security advisories.” Link “GitHub security advisories” to the repository’s advisory form. Render the studio draft again. The README and contributing guide already link to the policy.
- Apply the studio copy and assets by hand. Check image alt text and SVG support.
- Apply the release body and GitHub About copy by hand. Keep the historical tag and its assets intact.
