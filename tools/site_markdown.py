"""Generate GitHub-style anchors for Markdown headings."""

import re
from urllib.parse import unquote

REPOSITORY_BLOB_PREFIX = "/louiscalata/opos-gpu-link/blob/main/"

def markdown_anchors(source):
    anchors = set()
    fence = ""
    previous = ""
    for line in source.splitlines():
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
        heading = re.match(r"^ {0,3}#{1,6}\s+(.+?)\s*#*\s*$", line)
        if heading:
            title = heading[1]
        elif previous and re.fullmatch(r" {0,3}(?:=+|-+)\s*", line):
            title = previous
        else:
            previous = line.strip()
            continue
        previous = ""
        title = re.sub(r"!?\[([^\]]+)\]\([^)]+\)", r"\1", title)
        slug = re.sub(r"[^\w -]", "", title.lower()).replace(" ", "-")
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
