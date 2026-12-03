"""Check the public GPU Link drafts or regenerate the studio copy."""

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FACTS = Path("docs/facts/gpu-link-facts.json")
STUDIO = Path("docs/studio/gpu-link-page-draft.md")
TEMPLATE = STUDIO.with_suffix(".md.in")
RELEASE = "FINALPASS-release-body.md"
FIELD = re.compile(r"\{([a-z][a-z_]*|value)\}")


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
        declarations = re.sub(
            r"--(?:bg|surface|ink|muted|rule|live|answering|error|accent):\s*#[0-9a-fA-F]{6};",
            "",
            css.read_text(encoding="utf-8"),
        )
        if re.search(r":\s*[^{};]*(?:\#[0-9a-f]{3,8}\b|\brgba?\(|\bhsla?\()", declarations, re.I):
            yield "site/assets/site.css: use theme tokens for visual colors"


def check(root, facts, release, studio):
    values = {key: str(fact["value"]) for key, fact in facts.items()}
    texts = {}
    errors = []
    for key, fact in facts.items():
        for target, rule in fact["checks"].items():
            paths = [release] if target == RELEASE else sorted(root.glob(target))
            if not paths:
                errors.append(f"{target}: missing surface for {key}")
            for path in paths:
                if path not in texts:
                    texts[path] = path.read_text(encoding="utf-8") if path.is_file() else ""
                fields = {**values, "value": values[key]}
                pattern = render(rule, {name: re.escape(value) for name, value in fields.items()})
                surface = texts[path]
                if target == STUDIO.as_posix():
                    surface = surface.partition("\n---\n")[0]
                if not re.search(pattern, surface):
                    errors.append(f"{path.name if target == RELEASE else path.relative_to(root)}: "
                                  f"{key} expected {render(rule, fields)!r} ({fact['source']})")

    if texts.get(root / STUDIO) != studio:
        errors.append(f"{STUDIO}: differs from generated copy; run render-studio")
    errors.extend(check_visuals(root))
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
        studio = render((ROOT / TEMPLATE).read_text(encoding="utf-8"), values)
        if args.mode == "render-studio":
            (ROOT / STUDIO).write_text(studio, encoding="utf-8")
            return 0

        if args.repo_only:
            for fact in facts.values():
                fact["checks"].pop(RELEASE, None)
        elif not args.release_body.is_file():
            parser.error(f"missing {RELEASE}; supply --release-body or use --repo-only")

        errors, file_count = check(ROOT, facts, args.release_body, studio)
    except (OSError, ValueError, KeyError, re.error) as exc:
        print(f"sync_facts: {exc}", file=sys.stderr)
        return 1

    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print(f"Checked {len(facts)} facts across {file_count} files"
          + (" (external release draft skipped)." if args.repo_only else "."))
    return 0


if __name__ == "__main__":
    sys.exit(main())
