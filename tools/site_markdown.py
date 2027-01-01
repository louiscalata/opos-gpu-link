"""Generate GitHub-style anchors for Markdown headings."""

import re
from urllib.parse import unquote

REPOSITORY_BLOB_PREFIX = "/louiscalata/opos-gpu-link/blob/main/"
CODE_SPAN = r"(?<!`)(`+)(?!`).*?(?<!`)\1(?!`)"
NON_PARAGRAPH = re.compile(r"^ {0,3}(?:>|(?:[-+*]|[0-9]{1,9}[.)])(?:\s|$))")
UNDERSCORE_EMPHASIS = re.compile(r"(?<!\w)(_+)(?=[^\s_])(.+?)(?<![\s_])\1(?!\w)")


def heading_text(title):
    literals = []

    def stash_literal(span):
        literals.append(span[0])
        return f"\0{len(literals) - 1}\0"

    title = re.sub(CODE_SPAN, stash_literal, title.replace("\0", "\ufffd"))
    title = re.sub(r"!?\[([^\]]+)\]\([^)]+\)", r"\1", title)
    title = re.sub(
        r"(?<!\\)((?:\\\\)*)(?:<!--.*?-->|</?[a-zA-Z][\w-]*(?:\s+(?:[^<>\"']|\"[^\"]*\"|'[^']*')*)?/?>)",
        r"\1", title,
    )
    title = re.sub(r"(?<!\\)(?:\\\\)*\\_", stash_literal, title)
    while (plain := UNDERSCORE_EMPHASIS.sub(r"\2", title)) != title:
        title = plain
    return re.sub(r"\0(\d+)\0", lambda match: literals[int(match[1])], title)


def markdown_anchors(source):
    anchors = set()
    fence = ""
    previous = ""
    in_comment = False

    for line in source.splitlines():
        if in_comment:
            in_comment = "-->" not in line
            continue
        if marker := re.match(r"^ {0,3}(`{3,}|~{3,})", line):
            rest = line[marker.end():]
            if not fence:
                if marker[1][0] == "~" or "`" not in rest:
                    fence = marker[1]
                    previous = ""
                    continue
            else:
                if marker[1].startswith(fence) and not rest.strip():
                    fence = ""
                previous = ""
                continue
        if fence:
            continue
        if re.match(r"^ {0,3}<!--", line):
            in_comment = "-->" not in line
            previous = ""
            continue
        heading = re.match(r"^ {0,3}#{1,6}\s+(.+?)\s*#*\s*$", line)
        if heading:
            title = heading[1]
        elif previous and re.fullmatch(r" {0,3}(?:=+|-+)\s*", line):
            title = previous
        else:
            previous = "" if NON_PARAGRAPH.match(line) else line.strip()
            continue
        previous = ""
        slug = re.sub(r"[^\w -]", "", heading_text(title).lower()).replace(" ", "-")
        unique = slug
        suffix = 1
        while unique in anchors:
            unique = f"{slug}-{suffix}"
            suffix += 1
        anchors.add(unique)
    return anchors

def repository_link_error(repo, url):
    repo = repo.resolve()
    path = (repo / unquote(url.path.removeprefix(REPOSITORY_BLOB_PREFIX))).resolve()
    if not path.is_relative_to(repo) or not path.is_file():
        return "missing repository target"
    if url.fragment and path.suffix.lower() == ".md":
        source = path.read_text(encoding="utf-8")
        if unquote(url.fragment) not in markdown_anchors(source):
            return "missing repository fragment"
