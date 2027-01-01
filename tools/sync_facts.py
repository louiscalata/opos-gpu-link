"""Check the public GPU Link drafts or regenerate the studio copy."""

import argparse
import json
import re
import sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
FACTS = Path("docs/facts/gpu-link-facts.json")
STUDIO = Path("docs/studio/gpu-link-page-draft.md")
TEMPLATE = STUDIO.with_suffix(".md.in")
RELEASE = "FINALPASS-release-body.md"
FIELD = re.compile(r"\{([a-z][a-z_]*|value)\}")

DIAGRAMS = {
    "site/getting-started.html": ("pairing",),
    "site/how-it-works.html": ("system", "pairing", "question", "privacy"),
}
PUBLIC_COPY = (
    "README.md", "CONTRIBUTING.md", "SECURITY.md", "THIRD_PARTY.md",
    "HANDS-ON-RUNSHEET.md", "companion/*.md", "docs/**/*.md",
    "docs/diagrams/*.svg", "site/*.html", RELEASE,
)
STALE_COPY = (
    r"\bsame word\b",
    r"\bcover\b[^.<|\n]*\b(?:10/10|passed all 10 scripted steps)\b",
    r"\b(?:38[4]00|38[5]11)\b",
    r"\bthe second computer lane (?:is|was) off\b",
    r"\bBolt(?: E4B)? (?:is|was) (?:the )?(?:earlier )?primary\b",
    r"\bnothing lost\b",
    r"(?:six-digit|pairing) code[^.<\n]*\bInfo screen\b",
)
FORBIDDEN = dict.fromkeys(PUBLIC_COPY, STALE_COPY)
SECURITY_POLICY_SURFACES = ("README.md", "CONTRIBUTING.md")
SECURITY_REPORTING_SURFACES = ("SECURITY.md", "site/security.html", STUDIO.as_posix())
ISSUE_CONTACT = ".github/ISSUE_TEMPLATE/config.yml"
SECURITY_COPY = {
    "disabled": "GitHub private vulnerability reporting is disabled. Open a minimal public issue "
                "requesting a private channel. Keep vulnerability details out of the issue.",
    "enabled": "Report vulnerabilities privately through GitHub security advisories.",
}
ADVISORY_FORM = "https://github.com/louiscalata/opos-gpu-link/security/advisories/new"
PUBLIC_ISSUE = "https://github.com/louiscalata/opos-gpu-link/issues/new"


def svg_labels(source):
    diagram = ElementTree.fromstring(source)
    return ["".join(node.itertext()).strip() for node in diagram.iter()
            if node.tag.rsplit("}", 1)[-1] == "text"]


def check_diagram_labels(root):
    for target, diagrams in DIAGRAMS.items():
        path = root / target
        if not path.is_file():
            continue
        inline = re.findall(r'<svg\b(?![^>]*class="wire")[^>]*>.*?</svg>',
                            path.read_text(encoding="utf-8"), re.S)
        if len(inline) != len(diagrams):
            yield f"{target}: expected {len(diagrams)} inline diagrams"
            continue
        for index, name in enumerate(diagrams):
            standalone = f"docs/diagrams/{name}.svg"
            try:
                if svg_labels(inline[index]) != svg_labels((root / standalone).read_text(encoding="utf-8")):
                    yield f"{target}: SVG text labels differ from {standalone}"
            except (ElementTree.ParseError, OSError) as exc:
                yield f"{target}: cannot compare SVG labels with {standalone}: {exc}"


def checked_copy(path, text):
    if path.name != STUDIO.name:
        return text
    page, _, handoff = text.partition("\n---\n")
    replacement_cells = [line.rstrip().rsplit(" | ", 1)[-1].removesuffix(" |")
                         for line in handoff.splitlines() if line.startswith("| ")]
    return "\n".join([page, *replacement_cells])


def check_forbidden(root, release, forbidden):
    for target, rules in forbidden.items():
        paths = [release] if target == RELEASE else sorted(root.glob(target))
        for path in paths:
            if not path.is_file():
                continue
            surface = checked_copy(path, path.read_text(encoding="utf-8"))
            for rule in rules:
                if re.search(rule, surface, re.I):
                    yield f"{path.name if target == RELEASE else path.relative_to(root)}: forbidden copy ({rule})"


def check_security(root, state):
    expected = SECURITY_COPY[state]
    other = SECURITY_COPY["enabled" if state == "disabled" else "disabled"]
    for target in SECURITY_REPORTING_SURFACES:
        surface = (root / target).read_text(encoding="utf-8")
        if target == STUDIO.as_posix():
            surface = surface.partition("\n---\n")[0]
        visible = " ".join(re.sub(r"<[^>]+>|\[([^\]]+)\]\([^)]+\)",
                                  lambda match: match[1] or "", surface).split())
        if expected not in visible or other.split(".")[0] in visible:
            yield f"{target}: reporting instructions must match security_status={state}"
        if target != STUDIO.as_posix() and (ADVISORY_FORM in surface) != (state == "enabled"):
            yield f"{target}: advisory form link must match security_status={state}"
    for target in SECURITY_POLICY_SURFACES:
        surface = (root / target).read_text(encoding="utf-8")
        normalized = " ".join(surface.split())
        if not re.search(r"\]\(SECURITY\.md\) for vulnerability reporting\.", normalized):
            yield f"{target}: direct vulnerability reports to the security policy"
        if state == "disabled" and (ADVISORY_FORM in surface or "Report vulnerabilities privately" in normalized):
            yield f"{target}: private reporting is disabled"
    # The new-issue page shows this contact link even when the policy pages already match.
    contact = (root / ISSUE_CONTACT).read_text(encoding="utf-8")
    contact_text = " ".join(contact.split())
    contact_url = ADVISORY_FORM if state == "enabled" else PUBLIC_ISSUE
    stale_url = PUBLIC_ISSUE if state == "enabled" else ADVISORY_FORM
    if expected not in contact_text or other.split(".")[0] in contact_text:
        yield f"{ISSUE_CONTACT}: reporting instructions must match security_status={state}"
    if contact_url not in contact or stale_url in contact:
        yield f"{ISSUE_CONTACT}: contact link must match security_status={state}"


def render(template, values):
    return FIELD.sub(lambda match: values[match[1]], template)


def check_visuals(root):
    for path in sorted(root.glob("docs/diagrams/*.svg")):
        if not re.search(r"@media[^{}]*\(\s*prefers-color-scheme\s*:\s*dark\s*\)",
                         path.read_text(encoding="utf-8")):
            yield f"{path.relative_to(root)}: missing dark color-scheme media query"

    paint = re.compile(
        r"""\s(?:fill|stroke|color|bgcolor|stop-color)="(?!none"|currentColor"|transparent"|var\(--)[^"]*"
        |\s(?:fill|stroke|color|bgcolor|stop-color)='(?!none'|currentColor'|transparent'|var\(--)[^']*'""",
        re.IGNORECASE | re.VERBOSE,
    )
    for path in sorted(root.glob("site/*.html")):
        if paint.search(path.read_text(encoding="utf-8")):
            yield f"{path.relative_to(root)}: use theme tokens for visual colors"

    css = root / "site/assets/site.css"
    if css.is_file():
        source = re.sub(r'''("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|/\*.*?\*/''',
                        lambda match: match[1] or " ", css.read_text(encoding="utf-8"), flags=re.S)
        declarations = re.sub(
            r"(?<=[{;])\s*--(?:bg|surface|ink|muted|hairline|edge|live|working|error):"
            r"\s*#[0-9a-fA-F]{3}(?:[0-9a-fA-F]{3})?\s*;",
            "",
            source,
        )
        if re.search(r":\s*[^{};]*(?:\#[0-9a-f]{3,8}\b|\brgba?\(|\bhsla?\()", declarations, re.I):
            yield "site/assets/site.css: use theme tokens for visual colors"


def check(root, facts, release, studio, *, forbidden=None):
    values = {key: str(fact["value"]) for key, fact in facts.items()}
    texts = {}
    errors = []
    for key, fact in facts.items():
        for target, rule in fact["checks"].items():
            paths = [release] if target == RELEASE else sorted(root.glob(target))
            if not paths:
                errors.append(f"{target}: missing surface for {key}")
            for path in paths:
                name = path.name if target == RELEASE else path.relative_to(root)
                if path not in texts:
                    texts[path] = path.read_text(encoding="utf-8") if path.is_file() else ""
                fields = {**values, "value": values[key]}
                pattern = render(rule, {name: re.escape(value) for name, value in fields.items()})
                surface = texts[path]
                if path == root / STUDIO:
                    surface = surface.partition("\n---\n")[0]
                if path.suffix == ".html":
                    surface = re.sub(r'<span class="keep-together">([^<]+)</span>', r"\1", surface)
                if not re.search(pattern, surface):
                    errors.append(f"{name}: "
                                  f"{key} expected {render(rule, fields)!r} ({fact['source']})")

    studio_path = root / STUDIO
    if studio_path not in texts and studio_path.is_file():
        texts[studio_path] = studio_path.read_text(encoding="utf-8")
    if texts.get(studio_path) != studio:
        errors.append(f"{STUDIO}: differs from generated copy; run render-studio")
    errors.extend(check_visuals(root))
    errors.extend(check_diagram_labels(root))
    errors.extend(check_forbidden(root, release, FORBIDDEN if forbidden is None else forbidden))
    return errors, len(texts)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("check", "render-studio"))
    release_group = parser.add_mutually_exclusive_group()
    release_group.add_argument("--release-body", type=Path, default=ROOT.parent / RELEASE)
    release_group.add_argument("--repo-only", action="store_true",
                               help="skip the external release draft in CI")
    args = parser.parse_args()

    try:
        facts = json.loads((ROOT / FACTS).read_text(encoding="utf-8"))
        values = {key: str(fact["value"]) for key, fact in facts.items()}
        security_state = values["security_status"]
        values["security_status"] = SECURITY_COPY[security_state]
        studio = render((ROOT / TEMPLATE).read_text(encoding="utf-8"), values)
        if args.mode == "render-studio":
            (ROOT / STUDIO).write_text(studio, encoding="utf-8")
            return 0

        if args.repo_only:
            for fact in facts.values():
                fact["checks"].pop(RELEASE, None)
        elif not args.release_body.is_file():
            parser.error(f"missing {RELEASE}; supply --release-body or use --repo-only")

        release = ROOT / RELEASE if args.repo_only else args.release_body
        errors, file_count = check(ROOT, facts, release, studio)
        errors.extend(check_security(ROOT, security_state))
    except (OSError, ValueError, KeyError, re.error) as exc:
        print(f"sync_facts: {exc}", file=sys.stderr)
        return 1

    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    fact_count = sum(bool(fact["checks"]) for fact in facts.values()) + 1
    print(f"Checked {fact_count} facts across {file_count} files"
          + (" (external release draft skipped)." if args.repo_only else "."))
    return 0


if __name__ == "__main__":
    sys.exit(main())
