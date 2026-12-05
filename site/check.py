#!/usr/bin/env python3
"""Check the static Pages source with Python's standard library."""

import gzip
import re
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urljoin, urlsplit
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT.parent / "tools"))

from site_markdown import REPOSITORY_BLOB_PREFIX, repository_link_error  # noqa: E402

VOID = set("area base br col embed hr img input link meta param source track wbr".split())
PREFIX = "/opos-gpu-link/"
VALIDATION_BASE = "https://louiscalata.github.io" + PREFIX
SHARE_IMAGE = VALIDATION_BASE + "assets/gpu-link-share.png"
EMBEDDED_RESOURCES = {"embed", "iframe", "object", "video", "audio", "style"}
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
        self.design_nav = set()
        self.nav = None
        self.canonicals = []
        self.og_urls = []
        self.share_image = None
        self.twitter_card = None
        self.heading = 0
        self.h1s = 0
        self.stylesheets = []
        self.theme_colors = []
        self.in_contact_section = False
        self.contact_email = False

    def start(self, tag, attrs, closed=False):
        attrs = dict(attrs)
        line, _ = self.getpos()
        where = f"{self.path.name}:{line}"
        if not closed and tag not in VOID:
            self.stack.append((tag, where))
        if tag == "html" and not attrs.get("lang"):
            fail(where, "missing document language")
        if tag == "source":
            self.check_picture_source(attrs, where)
        if tag in EMBEDDED_RESOURCES or ("srcset" in attrs and tag != "source") or "style" in attrs:
            fail(where, f"unexpected resource-loading markup: <{tag}>")
        if tag == "img":
            self.check_alt(attrs, where)
        if tag == "base":
            fail(where, "unexpected base URL")
            return
        if tag == "script":
            script = PREFIX + "assets/site.js" if self.path.name == "404.html" else "assets/site.js"
            if attrs not in ({"src": script}, {"src": script, "defer": None}):
                fail(where, "only the shared local script is allowed")
        if tag == "svg" and attrs.get("aria-hidden") != "true" and not (
            attrs.get("aria-label") or attrs.get("aria-labelledby")
        ):
            fail(where, "SVG needs a text alternative or aria-hidden")
        if element_id := attrs.get("id"):
            if element_id in self.ids:
                fail(where, f"duplicate id {element_id!r}")
            self.ids.add(element_id)
        if tag == "h2" and attrs.get("id") == "changes-and-contact":
            self.in_contact_section = True
        if tag == "a" and self.in_contact_section and attrs.get("href") == "mailto:josephlouiscalata@gmail.com":
            self.contact_email = True
        self.check_design_nav(tag, attrs, where)
        self.check_heading(tag, where)
        self.check_link_and_meta(tag, attrs, where)

    def check_picture_source(self, attrs, where):
        target = attrs.get("srcset") or ""
        if (
            not self.stack or self.stack[-1][0] != "picture"
            or attrs.get("media") != "(prefers-color-scheme: light)"
            or not re.fullmatch(r"assets/[a-z0-9-]+\.png", target)
        ):
            fail(where, "expected one local PNG in a light-theme picture source")
            return
        self.links.append((where, target, True))

    def check_link_and_meta(self, tag, attrs, where):
        rel = attrs.get("rel")
        if tag == "link":
            if rel == "preload":
                if (attrs.get("as"), attrs.get("type")) != ("font", "font/woff2") or "crossorigin" not in attrs:
                    fail(where, "expected a cross-origin-enabled WOFF2 font preload")
            elif rel == "stylesheet":
                self.stylesheets.append(attrs.get("href"))
            elif rel == "canonical":
                self.canonicals.append(attrs.get("href"))
            elif rel not in {"icon", "apple-touch-icon", "stylesheet"}:
                fail(where, f"unexpected link relation: {rel}")
        for name in ("href", "src"):
            if name in attrs:
                resource = name == "src" or (tag == "link" and rel != "canonical")
                self.links.append((where, attrs[name] or "", resource))
        if tag == "meta" and attrs.get("property") == "og:url":
            self.og_urls.append(attrs.get("content"))
        if tag == "meta" and attrs.get("property") == "og:image":
            self.share_image = attrs.get("content")
            self.links.append((where, self.share_image or "", False))
        if tag == "meta" and attrs.get("name") == "theme-color":
            self.theme_colors.append((attrs.get("media"), attrs.get("content")))
        if tag == "meta" and attrs.get("name") == "twitter:card":
            self.twitter_card = attrs.get("content")

    def check_design_nav(self, tag, attrs, where):
        if tag == "nav":
            self.nav = attrs.get("aria-label")
        if tag == "a" and self.nav in {"Primary", "Site directory"}:
            design_path = PREFIX + "design.html" if self.path.name == "404.html" else "design.html"
            if attrs.get("href") == design_path:
                self.design_nav.add(self.nav)
                current = attrs.get("aria-current") == "page"
                if current != (self.path.name == "design.html"):
                    fail(where, "incorrect current-page state for the Design link")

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
        if tag == "nav":
            self.nav = None
        if tag == "section":
            self.in_contact_section = False
        if not self.stack or self.stack[-1][0] != tag:
            expected = f"</{self.stack[-1][0]}>" if self.stack else "no closing tag"
            fail(where, f"found </{tag}>; expected {expected}")
        else:
            self.stack.pop()

    def parse(self):
        content = self.path.read_bytes()
        self.feed(content.decode("utf-8"))
        self.close()
        if self.path.name == "privacy.html" and not self.contact_email:
            fail(self.path.name, "missing developer email link in Changes and contact")
        for tag, where in self.stack:
            fail(where, f"unclosed <{tag}>")
        for nav in {"Primary", "Site directory"} - self.design_nav:
            fail(self.path.name, f"missing Design link in {nav} navigation")
        if self.share_image != SHARE_IMAGE or self.twitter_card != "summary_large_image":
            fail(self.path.name, "expected the absolute Pages share image and large Twitter card")
        if self.h1s != 1:
            fail(self.path.name, "expected exactly one h1")
        if "main" not in self.ids:
            fail(self.path.name, "missing skip-link target")
        if len(gzip.compress(content)) > 12_288:
            fail(self.path.name, "exceeds the compressed HTML budget")


def check_link(where, origin, target, resource, pages):
    url = urlsplit(target)
    if not resource and target == "mailto:josephlouiscalata@gmail.com":
        return
    if (not resource and (url.scheme, url.netloc) == ("https", "github.com")
            and url.path.startswith(REPOSITORY_BLOB_PREFIX)):
        if error := repository_link_error(ROOT.parent, url):
            fail(where, f"{error} {target!r}")
        return
    if url.scheme or url.netloc:
        if not resource and url.scheme == "https" and url.netloc != urlsplit(VALIDATION_BASE).netloc:
            return
        if resource or (url.scheme, url.netloc) != ("https", urlsplit(VALIDATION_BASE).netloc):
            fail(where, f"invalid {'resource' if resource else 'link'} URL {target!r}")
            return
    resolved = urlsplit(urljoin(VALIDATION_BASE + origin, target))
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


def palette_sources(css):
    sources = {}
    screen_css = css.split("@media print", 1)[0]
    literals = re.findall(r"#[0-9a-fA-F]{6}\b", screen_css)
    for value in set(literal.upper() for literal in literals):
        if sum(literal.upper() == value for literal in literals) > 1:
            fail("tokens.css", f"duplicate source color {value}")
    for name, value in re.findall(r"--((?:light|dark)-[a-z]+):\s*([^;]+);", screen_css):
        if name in sources:
            fail("tokens.css", f"duplicate source token --{name}")
        sources[name] = value.strip()

    return sources


def resolve_color(value, sources, seen=()):
    if re.fullmatch(r"#[0-9a-fA-F]{6}", value):
        return value[1:].upper()
    reference = re.fullmatch(r"var\(--([a-z-]+)\)", value)
    if reference and reference[1] in sources and reference[1] not in seen:
        return resolve_color(sources[reference[1]], sources, (*seen, reference[1]))
    fail("tokens.css", f"invalid color source {value}")
    return None


def css_rules(css, context=()):
    """Yield style rules with their enclosing at-rules, preserving nesting."""
    css = re.sub(r"/\*.*?\*/", "", css, flags=re.DOTALL)
    cursor = 0
    while (opening := css.find("{", cursor)) != -1:
        header = " ".join(css[cursor:opening].split())
        depth, end = 1, opening + 1
        while end < len(css) and depth:
            depth += (css[end] == "{") - (css[end] == "}")
            end += 1
        if depth:
            fail("tokens.css", "unclosed CSS block")
            return
        body = css[opening + 1:end - 1]
        if header.startswith("@"):
            yield from css_rules(body, (*context, header))
        else:
            yield context, {part.strip() for part in header.split(",")}, body
        cursor = end


def check_contrast(css):
    sources = palette_sources(css)
    palettes = {}
    selectors = {
        "light": ((), {'.palette-light', ':root[data-theme="light"]'}),
        "dark": ((), {'.palette-dark', ':root', ':root[data-theme="dark"]'}),
        "system light": (("@media (prefers-color-scheme: light)",), {":root:not([data-theme])"}),
        "print": (("@media print",), {":root:root"}),
    }
    rules = list(css_rules(css))
    for theme, (context, required) in selectors.items():
        matches = [body for scope, names, body in rules if scope == context and names == required]
        if len(matches) != 1:
            fail("tokens.css", f"{theme}: missing or duplicate complete color palette in required context")
            continue
        palette = matches[0]
        colors = {}
        for name, value in re.findall(r"--([a-z]+):\s*([^;]+);", palette):
            if theme != "print" and value.strip() != f"var(--{'light' if theme == 'system light' else theme}-{name})":
                fail("tokens.css", f"{theme}: --{name} must reference its source token")
            color = resolve_color(value.strip(), sources)
            if color:
                colors[name] = color
        palettes[theme] = {name: value.upper() for name, value in colors.items()}
        # Hairlines are decorative. Control edges must be distinguishable.
        for fg in ("ink", "muted", "live", "working", "error", "edge"):
            threshold = 3 if fg == "edge" else 4.5
            for bg in ("bg", "surface"):
                if fg not in colors or bg not in colors:
                    fail("tokens.css", f"{theme}: missing --{fg} or --{bg}")
                    continue
                low, high = sorted((luminance(colors[fg]), luminance(colors[bg])))
                ratio = (high + 0.05) / (low + 0.05)
                if ratio < threshold:
                    fail("tokens.css", f"{theme}: --{fg} on --{bg} is {ratio:.2f}:1, needs {threshold}:1")

    return palettes


COLOR_LITERAL = re.compile(
    r"(?<![\w&])#(?:[0-9a-f]{8}|[0-9a-f]{6}|[0-9a-f]{4}|[0-9a-f]{3})(?![\w-])"
    r"|\b(?:rgba?|hsla?|hwb|lab|lch|oklab|oklch|color)\(", re.IGNORECASE,
)


# Standalone logo artwork mirrors Android launcher colours in brand/app-icon.
# These assets keep their brand palette independently of the site theme.
LOGO_PALETTE_ALLOWLIST = {"assets/favicon.svg", "assets/wordmark.svg"}


def check_palette_mirrors(pages, palettes):
    for path, page in pages.items():
        prefix = PREFIX if path.name == "404.html" else ""
        if page.stylesheets != [prefix + "assets/tokens.css", prefix + "assets/site.css"]:
            fail(path.name, "load tokens.css before site.css")
        expected = [
            (f"(prefers-color-scheme: {theme})", "#" + palettes.get(theme, {}).get("bg", ""))
            for theme in ("light", "dark")
        ]
        actual = [(media, (color or "").upper()) for media, color in page.theme_colors]
        if actual != expected:
            fail(path.name, "theme-color must match the light and dark --bg tokens")

    for path in ROOT.rglob("*"):
        if (path.suffix not in {".html", ".css", ".js", ".svg"}
                or path == ROOT / "assets/tokens.css"
                or path.relative_to(ROOT).as_posix() in LOGO_PALETTE_ALLOWLIST):
            continue
        content = path.read_text()
        if path.suffix == ".html":
            # These metadata values were checked through the HTML parser above.
            content = re.sub(r'<meta\s+name="theme-color"[^>]*>', "", content)
        if path.name == "design.html":
            def swatches(match, path=path):
                theme, body = match.groups()
                def swatch(item):
                    role, value = item.groups()
                    token = {"rule": "hairline", "answering": "working"}.get(role, role)
                    if value.upper() != palettes.get(theme, {}).get(token):
                        fail(path.name, f"{theme} swatch {role} must match --{token}")
                    return item[0].replace("#" + value, "")
                return re.sub(
                    r'<div class="swatch-([a-z]+)"><dt>[^<]+</dt><dd>#([0-9a-fA-F]{6})',
                    swatch, body,
                )
            content = re.sub(
                r'<div class="design-palette palette-(dark|light)">(.*?)</dl>',
                swatches, content, flags=re.DOTALL,
            )
            print_tokens = {
                "page and surface are white": "bg", "ink": "ink", "muted ink": "muted",
                "live": "live", "working": "working", "errors": "error",
                "decorative rule": "hairline",
            }
            def print_swatch(match, path=path, print_tokens=print_tokens):
                label, value = match.groups()
                if value.upper() != palettes.get("print", {}).get(print_tokens[label]):
                    fail(path.name, f"print {label} must match its token")
                if label == "page and surface are white" and value.upper() != palettes.get("print", {}).get("surface"):
                    fail(path.name, "print surface must match its token")
                return label
            content = re.sub(
                r"(" + "|".join(print_tokens) + r") \(#([0-9a-fA-F]{6})\)",
                print_swatch, content,
            )
        for match in COLOR_LITERAL.finditer(content):
            fail(str(path.relative_to(ROOT)), f"color literal {match[0]!r} belongs in tokens.css")


def check_indexing(pages):
    expected_urls = set()
    for path, page in pages.items():
        expected = []
        if path.name != "404.html":
            url = VALIDATION_BASE + ("" if path.name == "index.html" else path.name)
            expected = [url]
            expected_urls.add(url)
        if page.canonicals != expected or page.og_urls != expected:
            fail(path.name, f"expected canonical and og:url values {expected}")

    namespace = "{http://www.sitemaps.org/schemas/sitemap/0.9}"
    try:
        sitemap = ElementTree.parse(ROOT / "sitemap.xml").getroot()
    except (OSError, ElementTree.ParseError) as error:
        fail("sitemap.xml", str(error))
        return
    urls = [loc.text for loc in sitemap.findall(f"{namespace}url/{namespace}loc")]
    if sitemap.tag != f"{namespace}urlset" or len(urls) != len(expected_urls) or set(urls) != expected_urls:
        fail("sitemap.xml", "expected one entry per canonical page")


def check_css_resources(path, pages):
    resources = 0
    for match in re.finditer(r"""url\(\s*["']?([^"'\s)]+)["']?\s*\)""", path.read_text()):
        target = match.group(1)
        check_link(path.name, path.relative_to(ROOT).as_posix(), target, True, pages)
        asset = path.parent / unquote(urlsplit(target).path)
        if asset.is_file():
            resources += asset.stat().st_size
    return resources


def main():
    pages = {path: Page(path) for path in sorted(ROOT.glob("*.html"))}
    if ROOT / "design.html" not in pages:
        fail("site", "missing design.html")
    for page in pages.values():
        page.parse()
    for path, page in pages.items():
        for where, target, resource in page.links:
            check_link(where, path.name, target, resource, pages)

    check_indexing(pages)

    css = (ROOT / "assets/site.css").read_text()
    tokens = (ROOT / "assets/tokens.css").read_text()
    check_palette_mirrors(pages, check_contrast(tokens))
    if re.search(r"@import\b", css + tokens, re.IGNORECASE):
        fail("stylesheets", "CSS imports are not allowed")
    resources = sum(check_css_resources(path, pages) for path in (
        ROOT / "assets/site.css", ROOT / "assets/tokens.css",
    ))
    shared_assets = ("tokens.css", "site.css", "site.js", "favicon.svg", "favicon.ico", "apple-touch-icon.png")
    resources += sum((ROOT / "assets" / name).stat().st_size for name in shared_assets)
    if resources > 309_916:
        fail("assets", f"shared styles, script, fonts and branding exceed the resource budget ({resources} bytes)")

    total = sum(path.stat().st_size for path in ROOT.rglob("*") if path.is_file())
    if total > 450_000:  # Includes palette context, SVG and resource validation; next KB.
        fail("site", f"site must be at most 450 KB ({total:,} bytes)")

    if errors:
        print("\n".join(errors))
        return 1
    print(f"Checked {len(pages)} HTML pages, links, text alternatives, headings, canonical URLs, sitemap and theme and print contrast palettes.")
    print(f"Shared styles, script, fonts and branding: {resources:,} bytes.")
    print(f"Total site: {total:,} bytes.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
