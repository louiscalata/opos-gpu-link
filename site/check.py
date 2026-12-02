#!/usr/bin/env python3
"""Check the static Pages source with Python's standard library."""

import gzip
import re
import xml.etree.ElementTree as ET
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urljoin, urlsplit

ROOT = Path(__file__).resolve().parent
VOID = set("area base br col embed hr img input link meta param source track wbr".split())
CANONICAL = "https://louiscalata.github.io/opos-gpu-link/"
PREFIX = urlsplit(CANONICAL).path
EMBEDDED_RESOURCES = {"embed", "iframe", "script", "object", "source", "video", "audio"}
errors = []


def fail(location, message):
    errors.append(f"{location}: {message}")


class Page(HTMLParser):
    def __init__(self, path):
        super().__init__()
        self.path = path
        self.stack = []
        self.ids = set()
        self.links = []
        self.heading = 0
        self.h1s = 0
        self.canonical = None

    def start(self, tag, attrs, closed=False):
        attrs = dict(attrs)
        line, _ = self.getpos()
        where = f"{self.path.name}:{line}"
        if not closed and tag not in VOID:
            self.stack.append((tag, where))
        if tag == "html" and not attrs.get("lang"):
            fail(where, "missing document language")
        if tag in EMBEDDED_RESOURCES or "srcset" in attrs or "style" in attrs:
            fail(where, f"unexpected resource-loading markup: <{tag}>")
        if tag == "img":
            self.check_alt(attrs, where)
        if tag == "base" and (self.path.name != "404.html" or attrs.get("href") != PREFIX):
            fail(where, f"unexpected base URL; only the 404 page uses {PREFIX}")
        if tag == "svg" and attrs.get("aria-hidden") != "true" and not (
            attrs.get("aria-label") or attrs.get("aria-labelledby")
        ):
            fail(where, "SVG needs a text alternative or aria-hidden")
        if element_id := attrs.get("id"):
            if element_id in self.ids:
                fail(where, f"duplicate id {element_id!r}")
            self.ids.add(element_id)
        self.check_heading(tag, where)
        rel = attrs.get("rel")
        if tag == "link" and rel == "canonical":
            self.canonical = attrs.get("href")
        if tag == "link" and rel not in {"icon", "stylesheet", "canonical"}:
            fail(where, f"unexpected link relation: {rel}")
        if tag != "base":
            for name in ("href", "src"):
                if name in attrs:
                    resource = name == "src" or rel in {"stylesheet", "icon"}
                    self.links.append((where, attrs[name] or "", resource))
        if tag == "meta" and attrs.get("property") == "og:image":
            self.links.append((where, attrs.get("content") or "", False))

    def check_alt(self, attrs, where):
        decorative = attrs.get("role") == "presentation" or attrs.get("aria-hidden") == "true"
        if "alt" not in attrs or (not decorative and not (attrs["alt"] or "").strip()):
            fail(where, "image needs alt text or an explicit decorative role with empty alt")

    def check_heading(self, tag, where):
        if re.fullmatch(r"h[1-6]", tag):
            level = int(tag[1])
            if level > self.heading + 1:
                fail(where, f"heading jumps from level {self.heading} to {level}")
            self.heading = level
            self.h1s += level == 1

    def handle_starttag(self, tag, attrs):
        self.start(tag, attrs)

    def handle_startendtag(self, tag, attrs):
        if tag not in VOID and not any(open_tag == "svg" for open_tag, _ in self.stack):
            fail(self.path.name, f"unexpected self-closing HTML tag <{tag}>")
        self.start(tag, attrs, closed=True)

    def handle_endtag(self, tag):
        where = f"{self.path.name}:{self.getpos()[0]}"
        if not self.stack or self.stack[-1][0] != tag:
            expected = f"</{self.stack[-1][0]}>" if self.stack else "no closing tag"
            fail(where, f"found </{tag}>; expected {expected}")
        else:
            self.stack.pop()

    def parse(self):
        content = self.path.read_bytes()
        self.feed(content.decode("utf-8"))
        self.close()
        for tag, where in self.stack:
            fail(where, f"unclosed <{tag}>")
        if self.h1s != 1:
            fail(self.path.name, "expected exactly one h1")
        if "main" not in self.ids:
            fail(self.path.name, "missing skip-link target")
        if len(gzip.compress(content)) > 12_288:
            fail(self.path.name, "exceeds the compressed HTML budget")


def check_link(where, origin, target, resource, pages):
    url = urlsplit(target)
    if url.scheme or url.netloc:
        if not resource and url.scheme == "https" and url.netloc != urlsplit(CANONICAL).netloc:
            return
        if resource or (url.scheme, url.netloc) != ("https", urlsplit(CANONICAL).netloc):
            fail(where, f"invalid {'resource' if resource else 'link'} URL {target!r}")
            return
    resolved = urlsplit(urljoin(CANONICAL + origin, target))
    path = unquote(resolved.path)
    if not path.startswith(PREFIX):
        fail(where, f"link leaves the Pages prefix: {target!r}")
        return
    relative = path.removeprefix(PREFIX)
    if path.endswith("/"):
        relative += "index.html"
    local = (ROOT / relative).resolve()
    if not local.is_relative_to(ROOT) or not local.is_file():
        fail(where, f"missing target {target!r}")
    elif resolved.fragment and (
        local not in pages or unquote(resolved.fragment) not in pages[local].ids
    ):
        fail(where, f"missing fragment {target!r}")


def luminance(color):
    channels = [int(color[index:index + 2], 16) / 255 for index in (0, 2, 4)]
    red, green, blue = [
        value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4
        for value in channels
    ]
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue


def check_contrast(css):
    palettes = re.findall(r":root\s*\{([^}]+)\}", css)
    if len(palettes) != 2:
        fail("site.css", "expected two color palettes")
    for theme, palette in zip(("light", "dark"), palettes, strict=False):
        colors = dict(re.findall(r"--([a-z]+):\s*#([0-9a-fA-F]{6})\s*;", palette))
        for fg in ("ink", "muted", "live", "error", "rule"):
            threshold = 3 if fg == "rule" else 4.5
            for bg in ("paper", "wash"):
                if fg not in colors or bg not in colors:
                    fail("site.css", f"{theme}: missing --{fg} or --{bg}")
                    continue
                low, high = sorted((luminance(colors[fg]), luminance(colors[bg])))
                ratio = (high + 0.05) / (low + 0.05)
                if ratio < threshold:
                    fail("site.css", f"{theme}: --{fg} on --{bg} is {ratio:.2f}:1, needs {threshold}:1")


def main():
    pages = {path: Page(path) for path in sorted(ROOT.glob("*.html"))}
    for page in pages.values():
        page.parse()
    for path, page in pages.items():
        for where, target, resource in page.links:
            check_link(where, path.name, target, resource, pages)
        if path.name != "404.html":
            expected = CANONICAL + ("" if path.name == "index.html" else path.name)
            if page.canonical != expected:
                fail(path.name, f"expected canonical URL {expected}")

    css = (ROOT / "assets/site.css").read_text()
    check_contrast(css)
    resources = 0
    for match in re.finditer(r"""url\(\s*["']?([^"'\s)]+)["']?\s*\)""", css):
        target = match.group(1)
        check_link("site.css", "assets/site.css", target, True, pages)
        asset = ROOT / "assets" / target
        if asset.is_file():
            resources += asset.stat().st_size
    resources += sum((ROOT / "assets" / name).stat().st_size for name in ("site.css", "favicon.svg"))
    if resources > 309_916:
        fail("assets", f"shared styles, fonts and favicon exceed the resource budget ({resources} bytes)")

    namespace = "{http://www.sitemaps.org/schemas/sitemap/0.9}"
    sitemap = ET.parse(ROOT / "sitemap.xml")
    indexed = [node.text for node in sitemap.iterfind(f"{namespace}url/{namespace}loc")]
    expected = [page.canonical for page in pages.values() if page.path.name != "404.html"]
    if sorted(indexed) != sorted(expected):
        fail("sitemap.xml", "URLs must match indexable canonical pages")
    if f"Sitemap: {CANONICAL}sitemap.xml" not in (ROOT / "robots.txt").read_text().splitlines():
        fail("robots.txt", "missing sitemap directive")

    if errors:
        print("\n".join(errors))
        return 1
    print(f"Checked {len(pages)} HTML pages, links, text alternatives, headings and both contrast palettes.")
    print(f"Shared styles, fonts and favicon: {resources:,} bytes.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
