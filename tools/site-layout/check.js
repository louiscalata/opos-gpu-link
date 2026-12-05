'use strict';

// Check rendered text overlap, horizontal scroll and overflow, SVG label margins,
// images, fonts, assets, script errors, theme, and Reader mode. Emulated print
// checks overlap and overflow. Navigation and load-state waits fail after 90 seconds.
//
// Not covered:
// - Vertical text clipping inside fixed-height boxes.
// - SVG box checks can miss labels that cross a box border or sit wholly outside their box.
//   The checker looks for a box containing the label's midpoint, then its estimated anchor
//   as set by text-anchor, then its first character's start point, then a box that overlaps
//   the label horizontally at its midpoint height. It estimates the middle or end anchor
//   from the first and last character positions and always uses the first character's
//   baseline for the anchor's height. If none matches, only the SVG
//   edges are checked. A caption with its anchor exactly on a box edge can be assigned to that
//   box and reported for insufficient margins.
// - A layout finding normally fails the run only when both measurements report its key.
//   The key uses the element description, rendered text and occurrence among equals.
//   Horizontal page scroll always uses one fixed key. Different elements can share a key
//   across loads. Text changes, such as a counter or clock, or the appearance or disappearance of
//   a hidden copy with the same text can turn a real finding into a warning. A font error that
//   prevents one layout measurement preserves findings from the other.
// - Physical PDF pagination (print uses emulated media).
// - Widths and themes outside the test matrix.
// - The optional --large-text matrix in CI.

const fs = require('node:fs/promises');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { parseArgs } = require('node:util');
const { setTimeout: delay } = require('node:timers/promises');
const { chromium } = require('playwright-core');

const prefix = '/opos-gpu-link/';
const widths = [320, 375, 768, 1024, 1440];
const loadTimeout = 90_000;
const mimeTypes = {
  '.avif': 'image/avif',
  '.css': 'text/css',
  '.html': 'text/html; charset=utf-8',
  '.jpeg': 'image/jpeg',
  '.jpg': 'image/jpeg',
  '.js': 'text/javascript',
  '.json': 'application/json',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.txt': 'text/plain',
  '.webp': 'image/webp',
  '.woff2': 'font/woff2',
  '.xml': 'application/xml',
};

async function serveSite(directory, slowAssets) {
  const root = await fs.realpath(directory);
  const visits = new Map();
  const server = http.createServer(async (request, response) => {
    try {
      const pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname);
      if (pathname.startsWith(prefix)) {
        const relative = pathname.slice(prefix.length);
        if (slowAssets && relative === 'first-load.txt') {
          const key = request.url;
          const count = visits.get(key) ?? 0;
          response.end(count < (key.includes('?first-twice-') ? 2 : 1) ? 'first' : 'repeat');
          visits.set(key, count + 1);
          return;
        }
        const file = await fs.realpath(path.resolve(root, relative || 'index.html'));
        if (file.startsWith(root + path.sep)) {
          const content = await fs.readFile(file);
          if (slowAssets?.has(relative)) await delay(350);
          response.setHeader('Content-Type', mimeTypes[path.extname(file)] || 'application/octet-stream');
          response.end(content);
          return;
        }
      }
    } catch {
      // Missing or invalid paths get the same response.
    }
    response.writeHead(404).end('Not found');
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  return server;
}

function measureLayout(print) {
  const findings = [];
  const report = (check, detail, box, key = detail) => findings.push({
    check, detail, key, crop: box && { left: box.left + scrollX, top: box.top + scrollY,
      right: box.right + scrollX, bottom: box.bottom + scrollY },
  });
  const shorten = (value) => value.trim().replace(/\s+/g, ' ').slice(0, 50);
  const describe = (element) => {
    const classes = [...element.classList].map((name) => '.' + name).join('');
    return element.localName + classes + ' ' + JSON.stringify(shorten(element.textContent));
  };
  const px = (value) => value.toFixed(2);
  function visible(element, box) {
    if (box.width <= 0 || box.height <= 0 ||
        (!print && element.closest('details:not([open]) > :not(summary)')) ||
        hiddenByClipPath(element)) return false;
    if (element.checkVisibility({ opacityProperty: true, visibilityProperty: true })) return true;
    const style = getComputedStyle(element);
    if (style.display !== 'contents' || style.visibility !== 'visible') return false;
    let ancestor = element.parentElement;
    while (ancestor && getComputedStyle(ancestor).display === 'contents') ancestor = ancestor.parentElement;
    return ancestor?.checkVisibility({ opacityProperty: true });
  }
  const hiddenClips = new Map();
  function hiddenByClipPath(element) {
    if (!element) return false;
    if (!hiddenClips.has(element)) {
      hiddenClips.set(element, getComputedStyle(element).clipPath === 'inset(50%)' ||
        hiddenByClipPath(element.parentElement));
    }
    return hiddenClips.get(element);
  }
  const clipping = new Map();
  const clips = /^(auto|scroll|hidden|clip)$/;
  function clippedRect(element, box, includeSelf = false) {
    let { left, top, right, bottom } = box;
    let position = includeSelf ? 'static' : getComputedStyle(element).position;
    for (let parent = includeSelf ? element : element.parentElement; parent && parent !== document.documentElement;
      parent = parent.parentElement) {
      if (!clipping.has(parent)) {
        const style = getComputedStyle(parent);
        const svg = parent instanceof SVGElement;
        const box = parent.getBoundingClientRect();
        const layoutClip = (style.display !== 'inline' && style.display !== 'contents') || svg;
        const establishesFixed = style.transform !== 'none' || style.perspective !== 'none' ||
          style.filter !== 'none' || style.backdropFilter !== 'none' ||
          /layout|paint|strict|content/.test(style.contain) || style.containerType !== 'normal' ||
          /transform|perspective|filter|contain/.test(style.willChange);
        clipping.set(parent, {
          x: layoutClip && clips.test(style.overflowX), y: layoutClip && clips.test(style.overflowY),
          left: box.left + parent.clientLeft, top: box.top + parent.clientTop,
          width: svg ? box.width : parent.clientWidth, height: svg ? box.height : parent.clientHeight,
          establishesFixed, position: style.position,
        });
      }
      const clip = clipping.get(parent);
      if (position === 'fixed' && !clip.establishesFixed ||
          position === 'absolute' && !clip.establishesFixed && clip.position === 'static') continue;
      if (clip.x) {
        left = Math.max(left, clip.left);
        right = Math.min(right, clip.left + clip.width);
      }
      if (clip.y) {
        top = Math.max(top, clip.top);
        bottom = Math.min(bottom, clip.top + clip.height);
      }
      position = clip.position;
    }
    return right > left && bottom > top ? { left, top, right, bottom } : null;
  }

  const textSelector = 'p, li, h1, h2, h3, h4, h5, h6, figcaption, pre, dt, dd, summary, th, td, button, ' +
    'header a, footer a, main a.action, .device-labels span, .lane > span, svg text';
  const identities = new Map();
  const occurrences = new Map();
  const elements = [...document.body.querySelectorAll('*')];
  for (const element of elements) {
    const ownText = [...element.childNodes].filter((node) => node.nodeType === Node.TEXT_NODE)
      .map((node) => node.textContent).join('').trim();
    const text = (ownText || (element.innerText ?? element.textContent)).trim().replace(/\s+/g, ' ');
    if (!text && !element.checkVisibility()) continue;
    const description = JSON.stringify([element.closest('[id]')?.id, element.localName, [...element.classList],
      text]);
    const occurrence = occurrences.get(description) ?? 0;
    occurrences.set(description, occurrence + 1);
    identities.set(element, JSON.stringify([description, occurrence]));
  }
  const textBlocks = [...document.body.querySelectorAll(textSelector)].flatMap((element) => {
    const raw = element.getBoundingClientRect();
    if (!shorten(element.textContent) || !visible(element, raw)) return [];
    const box = clippedRect(element, raw);
    return box ? [{ element, box, id: identities.get(element) }] : [];
  });

  const textRects = new Map();
  function paintedText({ element, box }) {
    if (element instanceof SVGElement) return [box];
    if (!textRects.has(element)) {
      const rects = [];
      const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
      const range = document.createRange();
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        if (!node.textContent.trim()) continue;
        const parent = node.parentElement;
        range.selectNodeContents(node);
        for (const line of range.getClientRects()) {
          if (visible(parent, line)) {
            const clipped = clippedRect(parent, line, true);
            if (clipped) rects.push(clipped);
          }
        }
      }
      textRects.set(element, rects);
    }
    return textRects.get(element);
  }

  for (const [index, a] of textBlocks.entries()) {
    for (let j = index + 1; j < textBlocks.length; j++) {
      const b = textBlocks[j];
      if (a.element.contains(b.element) || b.element.contains(a.element)) continue;
      const x = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left);
      const y = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (x <= 3 || y <= 3) continue;
      if (!paintedText(a).some((first) => paintedText(b).some((second) =>
        Math.min(first.right, second.right) - Math.max(first.left, second.left) > 3 &&
        Math.min(first.bottom, second.bottom) - Math.max(first.top, second.top) > 3))) continue;
      report('overlap', `${describe(a.element)} and ${describe(b.element)} intersect ${px(x)} x ${px(y)} px`,
        { left: Math.min(a.box.left, b.box.left), top: Math.min(a.box.top, b.box.top),
          right: Math.max(a.box.right, b.box.right), bottom: Math.max(a.box.bottom, b.box.bottom) },
        JSON.stringify([a.id, b.id].sort()));
    }
  }

  const root = document.documentElement;
  for (const element of elements) {
    if (element.namespaceURI !== 'http://www.w3.org/1999/xhtml') continue;
    const { clientWidth, scrollWidth } = element;
    if (scrollWidth - clientWidth <= 2 || !visible(element, element.getBoundingClientRect())) continue;
    const style = getComputedStyle(element);
    if (style.display === 'inline' || style.overflowX !== 'visible') continue;
    const box = element.getBoundingClientRect();
    if (!clippedRect(element, box)) continue;
    const paintedBox = style.backgroundColor !== 'rgba(0, 0, 0, 0)' || style.backgroundImage !== 'none' ||
      parseFloat(style.borderLeftWidth) > 0 || parseFloat(style.borderRightWidth) > 0 ||
      style.boxShadow !== 'none' || (style.outlineStyle !== 'none' && parseFloat(style.outlineWidth) > 0);
    const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
    const range = document.createRange();
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (!node.textContent.trim() || hiddenByClipPath(node.parentElement)) continue;
      range.selectNodeContents(node);
      const overflowing = [...range.getClientRects()].find((line) => {
        if (line.width <= 0 || line.right <= box.right + 2) return false;
        if (!clippedRect(node.parentElement, {
          left: box.left, top: line.top, right: box.right, bottom: line.bottom,
        })) return false;
        const clipped = clippedRect(node.parentElement, line);
        return !clipped || clipped.right < line.right - 2 || paintedBox;
      });
      if (overflowing) {
        report('overflow', `${describe(element)} scrollWidth=${scrollWidth} clientWidth=${clientWidth}`,
          { left: box.left, top: overflowing.top, right: overflowing.right, bottom: overflowing.bottom },
          `box:${identities.get(element)}`);
        break;
      }
    }
  }

  for (const { element, box, id } of textBlocks) {
    if (element.namespaceURI === 'http://www.w3.org/1999/xhtml' &&
        (box.left < -0.5 || box.right > root.clientWidth + 0.5)) {
      report('overflow', `${describe(element)} left=${px(box.left)} right=${px(box.right)} viewport=${root.clientWidth}`, box, `viewport:${id}`);
    }
  }
  if (print) return findings;

  if (root.scrollWidth > root.clientWidth) {
    const culprit = [...document.body.querySelectorAll('*')].find((element) => {
      const box = element.getBoundingClientRect();
      return box.right >= root.scrollWidth - 0.5 && clippedRect(element, box)?.right >= root.scrollWidth - 0.5;
    });
    report('horizontal scroll', `html scrollWidth=${root.scrollWidth} clientWidth=${root.clientWidth}` +
      (culprit ? ` at ${describe(culprit)}` : ''), culprit?.getBoundingClientRect(), 'root');
  }

  for (const svg of document.querySelectorAll('svg')) {
    const svgBox = svg.getBoundingClientRect();
    const matrix = svg.getScreenCTM();
    if (!matrix || !svgBox.width || !svgBox.height) continue;
    const scaleX = Math.hypot(matrix.a, matrix.b);
    const scaleY = Math.hypot(matrix.c, matrix.d);
    if (!scaleX || !scaleY) continue;
    const rects = [...svg.querySelectorAll('rect')]
      .filter((rect) => rect.ownerSVGElement === svg)
      .map((rect) => rect.getBoundingClientRect())
      .filter((box) => box.width > 0 && box.height > 0)
      .sort((a, b) => a.width * a.height - b.width * b.height);
    for (const label of svg.querySelectorAll('text')) {
      if (label.ownerSVGElement !== svg) continue;
      const box = label.getBoundingClientRect();
      if (!visible(label, box)) continue;
      const length = label.getNumberOfChars();
      if (!length) continue;
      const x = (box.left + box.right) / 2;
      const y = (box.top + box.bottom) / 2;
      const labelMatrix = label.getScreenCTM();
      const start = label.getStartPositionOfChar(0).matrixTransform(labelMatrix);
      const alignment = getComputedStyle(label).textAnchor;
      let anchorX = start.x;
      if (alignment !== 'start') {
        const end = label.getEndPositionOfChar(length - 1).matrixTransform(labelMatrix);
        anchorX = alignment === 'middle' ? (start.x + end.x) / 2 : end.x;
      }
      const rect = rects.find((r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) ??
        rects.find((r) => anchorX >= r.left && anchorX <= r.right && start.y >= r.top && start.y <= r.bottom) ??
        rects.find((r) => start.x >= r.left && start.x <= r.right && start.y >= r.top && start.y <= r.bottom) ??
        rects.find((r) => box.right > r.left && box.left < r.right && y >= r.top && y <= r.bottom);
      for (const [edge, bounds, minimumX, minimumY] of [
        ['SVG', svgBox, -0.1, -0.1], ['box', rect, 4, 2],
      ]) {
        if (!bounds) continue;
        const left = (box.left - bounds.left) / scaleX;
        const right = (bounds.right - box.right) / scaleX;
        const top = (box.top - bounds.top) / scaleY;
        const bottom = (bounds.bottom - box.bottom) / scaleY;
        if (left < minimumX || right < minimumX || top < minimumY || bottom < minimumY) {
          report('diagram labels', `${describe(label)} ${edge} margins left=${px(left)} right=${px(right)} top=${px(top)} bottom=${px(bottom)} SVG units`, svgBox, `${identities.get(label)}:${edge}`);
        }
      }
    }
  }

  for (const img of document.images) {
    if (img.checkVisibility() && (!img.complete || img.naturalWidth === 0)) {
      report('broken images', `${describe(img)} src=${JSON.stringify(img.currentSrc || img.getAttribute('src'))} complete=${img.complete} naturalWidth=${img.naturalWidth}`, img.getBoundingClientRect());
      findings.at(-1).url = img.currentSrc || img.src;
    }
  }
  return findings;
}

async function enableFontSwap(page) {
  return page.evaluate(() => {
    const localOnly = new Map();
    function prepareRules(sheet) {
      let rules;
      try {
        rules = sheet.cssRules;
      } catch (error) {
        if (error.name !== 'SecurityError') throw error;
        return;
      }
      for (const rule of rules) {
        if (rule instanceof CSSFontFaceRule) {
          const family = rule.style.getPropertyValue('font-family').replace(/^["']|["']$/g, '').toLowerCase();
          const source = rule.style.getPropertyValue('src');
          const local = /^local\(/i.test(source) && !/url\(/i.test(source);
          localOnly.set(family, local && localOnly.get(family) !== false);
          if (rule.style.getPropertyValue('font-display') === 'optional') {
            rule.style.setProperty('font-display', 'swap');
          }
        }
        if (rule.cssRules) prepareRules(rule);
        if (rule instanceof CSSImportRule && rule.styleSheet) prepareRules(rule.styleSheet);
      }
    }
    for (const sheet of document.styleSheets) prepareRules(sheet);
    return [...localOnly].filter(([, local]) => local).map(([family]) => family);
  });
}

async function settleImages(page) {
  await page.evaluate(async () => {
    const images = [...document.images].filter((img) => img.checkVisibility());
    await Promise.all(images.map(async (img) => {
      if (!img.complete) {
        await new Promise((resolve) => {
          const done = () => {
            img.removeEventListener('load', done);
            img.removeEventListener('error', done);
            resolve();
          };
          img.addEventListener('load', done);
          img.addEventListener('error', done);
          if (img.loading === 'lazy') img.loading = 'eager';
        });
      }
      await img.decode().catch(() => {});
    }));
  });
}

async function captureFindings(page, findings, directory, state, offset = 0) {
  if (!directory || !findings.length) return;
  const size = await page.evaluate(() => ({
    width: Math.max(1, document.documentElement.scrollWidth),
    height: Math.max(1, document.documentElement.scrollHeight),
  }));
  for (const [index, { crop }] of findings.entries()) {
    const top = Math.min(Math.max(0, size.height - 24), Math.max(0, Math.floor((crop?.top ?? 0) - 24)));
    const bottom = Math.min(size.height, Math.max(top + 24, Math.ceil((crop?.bottom ?? 180) + 24)));
    const left = Math.min(Math.max(0, size.width - 24), Math.max(0, Math.floor((crop?.left ?? 0) - 24)));
    const right = Math.min(size.width, Math.max(left + 24, Math.ceil((crop?.right ?? size.width) + 24)));
    await page.screenshot({ path: path.join(directory, `${state}-${offset + index + 1}.png`),
      fullPage: true, clip: { x: left, y: top, width: Math.max(1, right - left), height: Math.max(1, bottom - top) },
    });
  }
}

function popupLoad(popup) {
  return popup.waitForLoadState('load', { timeout: loadTimeout }).catch((error) => popup.isClosed() ? null : error);
}

async function measureState(browser, origin, { name, width, colorScheme, mode }, onMeasured, ignoreFontRetry) {
  const print = mode === 'print';
  const context = await browser.newContext({
    viewport: { width, height: 900 },
    colorScheme,
    reducedMotion: 'reduce',
    serviceWorkers: 'block',
  });
  try {
    await context.addInitScript(({ origin, reader }) => {
      if (location.origin === origin) localStorage.setItem('opos-reader', String(reader));
    }, { origin, reader: mode === 'reader' });

    const findings = [];
    const report = (check, detail) => findings.push({ check, detail });
    const sanitize = (value) => value.split(origin).join('').replace(/\s+/g, ' ').trim();
    const local = (url) => new URL(url).origin === origin;
    const external = (url) => {
      const target = new URL(url);
      target.username = '';
      target.password = '';
      target.hash = '';
      target.search = '';
      report('external request', sanitize(target.href));
    };
    await context.route('**/*', (route) => {
      const url = route.request().url();
      if (local(url) || /^(data|blob):/.test(url)) return route.continue();
      external(url);
      return route.abort('blockedbyclient');
    });
    await context.routeWebSocket('**/*', (socket) => {
      const url = socket.url();
      if (local(url.replace(/^ws:/, 'http:'))) socket.connectToServer();
      else {
        external(url);
        return socket.close();
      }
    });

    const page = await context.newPage();
    const popups = [];
    context.on('page', (popup) => popups.push(popupLoad(popup)));
    if (print) await page.emulateMedia({ media: 'print' });
    const consoleErrors = [];
    const failed = new Set();
    const badResponses = new Set();
    const badImageResponses = new Set();
    page.on('pageerror', (error) => {
      if (!print) report('script errors', 'pageerror: ' + sanitize(error.message));
    });
    page.on('console', (message) => {
      if (!print && message.type() === 'error') consoleErrors.push(message);
    });
    context.on('requestfailed', (request) => {
      failed.add(request.url());
      const reason = request.failure()?.errorText ?? 'failed';
      if (!print && local(request.url()) && !badResponses.has(request) && reason !== 'net::ERR_ABORTED') {
        report('broken images', `${sanitize(request.url())} ${reason}`);
      }
    });
    context.on('response', (response) => {
      if (!print && local(response.url()) && response.status() >= 400) {
        failed.add(response.url());
        badResponses.add(response.request());
        badImageResponses.add(response.url());
        report('broken images', `${sanitize(response.url())} HTTP ${response.status()}`);
      }
    });

    await page.goto(origin + prefix + encodeURIComponent(name), { waitUntil: 'load', timeout: loadTimeout });
    if (print) await page.evaluate(() => dispatchEvent(new Event('beforeprint')));
    await page.addStyleTag({ content: '*, *::before, *::after {animation:none !important; transition:none !important}' });
    if (mode === 'large-text') {
      await page.evaluate(() => {
        const root = document.documentElement;
        root.style.setProperty('font-size', `${2 * parseFloat(getComputedStyle(root).fontSize)}px`, 'important');
      });
    }
    const localOnly = await enableFontSwap(page);
    await settleImages(page);
    await page.waitForLoadState('networkidle', { timeout: loadTimeout });
    for (const popup of popups) {
      const error = await popup;
      if (error) throw error;
    }
    const fontErrors = await page.evaluate(async (localOnly) => {
      document.documentElement.getBoundingClientRect();
      await document.fonts.ready;
      return [...document.fonts].filter((face) => face.status === 'error' &&
        !localOnly.includes(face.family.replace(/^["']|["']$/g, '').toLowerCase()))
        .map((face) => `${face.family} ${face.style} ${face.weight}`).sort();
    }, localOnly);
    if (fontErrors.length && !ignoreFontRetry) return null;
    for (const message of consoleErrors) {
      if (message.text().startsWith('Failed to load resource:') && failed.has(message.location().url)) continue;
      report('script errors', 'console: ' + sanitize(message.text()));
    }
    if (fontErrors.length) report('fonts not loaded', fontErrors.join(', '));
    if (!print) {
      const stateFindings = await page.evaluate(({ colorScheme, reader }) => {
        const root = document.documentElement;
        const result = [];
        if (root.hasAttribute('data-reader') !== reader) {
          result.push(['reader mode', reader ? 'html is missing data-reader' : 'html unexpectedly has data-reader']);
        }
        const actual = getComputedStyle(root).colorScheme;
        if (!matchMedia('(prefers-color-scheme: ' + colorScheme + ')').matches || actual !== colorScheme) {
          result.push(['color scheme', `expected ${colorScheme}, html color-scheme=${actual}`]);
        }
        function candidateUrls(srcset) {
          const urls = [];
          let remaining = srcset.trim();
          while (remaining) {
            const [url] = remaining.match(/^\S+/);
            urls.push(url.replace(/,+$/, ''));
            remaining = remaining.slice(url.length);
            if (!url.endsWith(',')) remaining = remaining.replace(/^[^,]*(?:,|$)/, '');
            remaining = remaining.replace(/^[\s,]+/, '');
          }
          return urls.filter(Boolean);
        }
        for (const picture of document.querySelectorAll('picture')) {
          const sources = [...picture.querySelectorAll(':scope > source')];
          const light = sources.filter((source) => source.hasAttribute('data-light-capture') ||
            /prefers-color-scheme\s*:\s*light\b/.test(source.media));
          const img = picture.querySelector('img');
          if (!light.length || !img || !img.checkVisibility()) continue;
          const expected = colorScheme === 'light' ? light : sources.filter((source) => !light.includes(source));
          const matching = expected.filter((source) => !source.media || matchMedia(source.media).matches);
          const candidates = [];
          let hasUntypedSource = false;
          for (const source of matching) {
            const urls = candidateUrls(source.srcset);
            if (!urls.length) continue;
            candidates.push(...urls);
            if (!source.type) {
              hasUntypedSource = true;
              break;
            }
          }
          if (colorScheme === 'light' && !candidates.length) {
            candidates.push(...light.flatMap((source) => candidateUrls(source.srcset)));
          }
          if (colorScheme === 'dark' && !hasUntypedSource) {
            candidates.push(...candidateUrls(img.srcset));
            if (img.getAttribute('src')) candidates.push(img.getAttribute('src'));
          }
          if (candidates.length && !candidates.some((candidate) =>
            img.currentSrc === new URL(candidate, document.baseURI).href)) {
            result.push(['color scheme', `expected capture ${candidates.join(', ')}, selected ${img.currentSrc || '(empty)'}`]);
          }
        }
        return result;
      }, { colorScheme, reader: mode === 'reader' });
      for (const [check, detail] of stateFindings) report(check, sanitize(detail));
    }
    if (!fontErrors.length) {
      for (const finding of await page.evaluate(measureLayout, print)) {
        if (finding.check === 'broken images' && badImageResponses.has(finding.url)) continue;
        findings.push({ ...finding, layout: true, detail: sanitize(finding.detail) });
      }
    }
    findings.sort((a, b) => a.check.localeCompare(b.check) || a.detail.localeCompare(b.detail));
    const measurement = { findings, measuredLayout: !fontErrors.length };
    if (onMeasured) await onMeasured(page, measurement);
    return measurement;
  } finally {
    await context.close();
  }
}

async function checkState(browser, origin, state, evidence) {
  const run = async (onMeasured) =>
    await measureState(browser, origin, state, onMeasured) ??
    await measureState(browser, origin, state, onMeasured, true);
  const key = (finding) => JSON.stringify([finding.check, finding.key ?? finding.detail]);
  const result = { ...state, findings: [], warnings: [] };
  const { name, width, colorScheme, mode } = state;
  const label = `${name}-${width}-${colorScheme}-${mode}`;
  const confirm = async (initial, initialPage) => {
    if (!initial.findings.length) return;
    const pending = new Map();
    for (const finding of initial.findings) {
      const id = key(finding);
      if (!pending.has(id)) pending.set(id, []);
      pending.get(id).push(finding);
    }
    const repeated = await run(async (page, repeated) => {
      for (const finding of repeated.findings) {
        const matches = pending.get(key(finding));
        if (matches?.length) {
          matches.shift();
          result.findings.push(finding);
        } else if (finding.check === 'fonts not loaded' || (finding.layout && !initial.measuredLayout)) {
          result.findings.push(finding);
        }
      }
      await captureFindings(page, result.findings, evidence, label);
    });
    const retained = [];
    for (const finding of [...pending.values()].flat()) {
      if (finding.check === 'fonts not loaded' || (finding.layout && !repeated.measuredLayout)) {
        retained.push(finding);
      } else {
        result.warnings.push(finding);
      }
    }
    await captureFindings(initialPage, retained, evidence, label, result.findings.length);
    result.findings.push(...retained);
  };
  if (evidence) {
    await run((page, initial) => confirm(initial, page));
  } else {
    await confirm(await run());
  }
  return result;
}

async function checkSite(directory, { largeText, evidence, screenWidths = widths, slowAssets } = {}) {
  const pages = (await fs.readdir(directory)).filter((name) => name.endsWith('.html')).sort();
  if (!pages.length) throw new Error('The site directory contains no HTML pages.');
  if (evidence) await fs.mkdir(evidence, { recursive: true });
  let browser;
  try {
    browser = await chromium.launch({ channel: 'chrome' });
  } catch (error) {
    console.error('site layout: could not launch system Google Chrome (channel chrome): ' + error.message);
    process.exitCode = 2;
    return;
  }

  let server;
  try {
    server = await serveSite(directory, slowAssets);
    const origin = 'http://127.0.0.1:' + server.address().port;
    const states = screenWidths.flatMap((width) => ['light', 'dark'].flatMap((colorScheme) =>
      ['standard', 'reader'].map((mode) => ({ width, colorScheme, mode }))));
    states.push({ width: 794, colorScheme: 'light', mode: 'print' });
    if (largeText) {
      for (const width of [375, 1280]) states.push({ width, colorScheme: 'light', mode: 'large-text' });
    }
    const queue = states.flatMap((state) => pages.map((name) => ({ ...state, name })));
    const results = [];
    let failure;
    await Promise.all(Array.from({ length: 4 }, async () => {
      try {
        while (!failure && queue.length) {
          results.push(await checkState(browser, origin, queue.shift(), evidence));
        }
      } catch (error) {
        failure ??= error;
      }
    }));
    if (failure) throw failure;
    if (evidence) {
      const rows = results.flatMap((state) => state.findings.map((finding, index) => {
        const { name, width, colorScheme, mode } = state;
        return `${formatFinding(state, finding)}\t${name}-${width}-${colorScheme}-${mode}-${index + 1}.png`;
      }));
      await fs.writeFile(path.join(evidence, 'findings.tsv'), rows.length ? rows.sort().join('\n') + '\n' : '');
    }
    return results;
  } finally {
    try {
      await browser.close();
    } finally {
      if (server) {
        await new Promise((resolve) => {
          server.close(resolve);
          server.closeAllConnections();
        });
      }
    }
  }
}

function formatFinding({ name, width, colorScheme, mode }, { check, detail }) {
  return `${name} ${width}px ${colorScheme} ${mode} ${check}: ${detail}`;
}

function printResults(results) {
  const lines = results.flatMap((state) => state.findings.map((finding) => formatFinding(state, finding)));
  for (const warning of results.flatMap((state) =>
    state.warnings.map((finding) => formatFinding(state, finding))).sort()) {
    console.error('warning (not reproduced): ' + warning);
  }
  for (const line of lines.sort()) console.log(line);
  console.log(`site layout: ${results.length} page states checked, ${lines.length} findings`);
  return lines.length;
}

async function selfTest() {
  const loadError = new Error('Fixture popup wait failed');
  const failedPopup = popupLoad({
    waitForLoadState: async () => { throw loadError; },
    isClosed: () => false,
  });
  await delay(0);
  if (await failedPopup !== loadError) throw new Error('self-test failed: popup load error was lost');

  const overlap = 'p {position:absolute; top:0; margin:0}';
  const paragraphs = '<p>First block</p><p>Second block</p>';
  const onVisit = (key, action) => `<script>
    fetch('first-load.txt?${key}-' + [innerWidth, matchMedia('(prefers-color-scheme:dark)').matches,
      localStorage.getItem('opos-reader')].join('-')).then((response) => response.text()).then((visit) => {
      ${action}
    });
    </script>`;
  const failFontOn = (visit) => `if (visit === '${visit}') {
    const font = new FontFace('Broken', 'url("data:font/woff2,broken")');
    document.fonts.add(font);
    font.load().catch(() => {});
  }`;
  const fixtures = {
    clean: ['.clip {position:relative; overflow:auto; width:75px} .clip p {margin:0; width:200px}' +
      '.neighbor {position:absolute; left:95px; top:8px; margin:0}' +
      'details p {position:absolute; top:0; margin:0} .sr-only {position:absolute; top:0; clip-path:inset(50%)}',
      '<div class="clip"><p><a class="action">Long scrollable text</a></p></div>' +
      '<p class="neighbor">Outside the scroller</p><details><summary>Closed</summary>' +
      paragraphs + '</details><button class="sr-only">Hidden</button>', () => []],
    'unpainted overflow': ['section {background:#fff; padding:24px; width:140px; overflow:auto}' +
      'p {width:90px; white-space:nowrap; font:16px Fixture} @font-face {font-family:Fixture; src:url(dark-font.woff2)}',
      '<section><p>Troubleshooting</p></section>', () => []],
    'offscreen overflow': ['section {overflow:auto; width:200px; height:24px}' +
      'p {width:40px; white-space:nowrap; margin:0} .spacer {height:100px}',
      '<section><div class="spacer"></div><p>Scrollable text offscreen</p></section>' +
      '<section><p>Short<br><br>Scrollable text offscreen</p></section>', () => []],
    'outlined overflow': ['p {width:40px; white-space:nowrap; outline:1px solid}',
      '<p>Text outside the outline</p>', () => ['overflow']],
    'shadowed overflow': ['p {width:40px; white-space:nowrap; box-shadow:0 0 0 1px black}',
      '<p>Text outside the shadow</p>', () => ['overflow']],
    'inline ancestor': ['span {overflow:hidden} button {position:relative; margin-right:-75px}',
      '<span><button>First label</button><button>Second label</button></span>', () => ['overlap']],
    'fixed escapes clip': ['section {overflow:hidden; width:20px; height:20px; margin-top:100px}' + overlap.replace('absolute', 'fixed'),
      `<section>${paragraphs}</section>`, () => ['overlap']],
    'absolute escapes clip': ['section {overflow:hidden; width:20px; height:20px; margin-top:100px}' + overlap,
      `<section>${paragraphs}</section>`, () => ['overlap']],
    'nested SVG overlap': ['', '<svg width="260" height="80"><svg width="260" height="80">' +
      '<text x="10" y="40">First label</text><text x="10" y="40">Second label</text></svg></svg>', () => ['overlap']],
    'opaque stylesheet': ['', '<link rel="stylesheet" href="data:text/css,p%7Bcolor%3Ablack%7D"><p>Visible text</p>', () => []],
    'hidden ancestor': [overlap + 'div {position:absolute; clip-path:inset(50%); width:150px; height:80px}',
      `<div>${paragraphs}</div>`, () => []],
    overlap: [overlap, paragraphs, () => ['overlap']],
    'disjoint text': [overlap + 'p {width:260px; font:16px sans-serif} p + p {text-align:right}',
      paragraphs, () => []],
    'clipped text range': [overlap + 'p {width:260px; font:16px sans-serif}' +
      'p:first-child {width:110px; white-space:nowrap; overflow:hidden; text-overflow:ellipsis}' +
      'p + p {text-align:right}',
      '<p>This text extends beyond the clipped heading</p><p>Right label</p>', () => []],
    'boxless text wrapper': [overlap + 'span {display:contents}',
      '<p><span><span>First block</span></span></p><p>Second block</p>', () => ['overlap']],
    'hidden boxless text wrapper': [overlap + 'span {display:contents; visibility:hidden}',
      '<p><span>First block</span></p><p>Second block</p>', () => []],
    'scroll overlap': [overlap + 'section {position:relative; height:80px; overflow:auto}',
      `<section>${paragraphs}</section>`, () => ['overlap']],
    'separate scrollers': ['section {position:absolute; top:0; height:80px; width:160px; overflow:auto}',
      '<section><p>First block</p></section><section><p>Second block</p></section>', () => ['overlap']],
    'print overlap': ['p {position:absolute; top:2em; margin:0} details {position:relative}',
      `<details><summary>Question</summary>${paragraphs}</details>
      <script>addEventListener('beforeprint', () => document.querySelector('details').open = true);</script>`,
      (mode) => mode === 'print' ? ['overlap'] : []],
    'print disclosure CSS': ['details {position:relative} p {position:absolute; top:2em; margin:0}' +
      '@media print {details::details-content {content-visibility:visible; display:block}}',
      `<details><summary>Question</summary>${paragraphs}</details>`,
      (mode) => mode === 'print' ? ['overlap'] : []],
    'horizontal scroll': ['html,body {margin:0} div {position:absolute; left:100%; width:20px; height:2px}',
      '<div></div>', (mode) => mode === 'print' ? [] : ['horizontal scroll']],
    'one-pixel scroll': ['html,body {margin:0} div {position:absolute; left:100%; width:1px; height:24px; background:black}',
      '<div></div>', (mode) => mode === 'print' ? [] : ['horizontal scroll']],
    overflow: ['section {overflow:hidden; width:45px} p {width:40px; white-space:nowrap}',
      '<section><p>A line wider than its box</p></section>', () => ['overflow']],
    'left edge': ['p {position:relative; left:-20px; width:200px}', '<p>Outside</p>', () => ['overflow']],
    'diagram labels': ['text {font-size:16px}', '<svg width="280" height="80"><rect x="100" y="10" width="80" height="55"/>' +
      '<text x="140" y="45" text-anchor="middle">A label past its box</text></svg>',
      (mode) => mode === 'print' ? [] : ['diagram labels']],
    'scaled-up cramped diagram': ['text {font:16px monospace}',
      '<svg width="160" height="100" viewBox="0 0 80 50"><rect width="28" height="45"/>' +
      '<text x="6" y="29">AB</text></svg>', (mode) => mode === 'print' ? [] : ['diagram labels']],
    'escaped diagram center': ['text {font:16px monospace}',
      '<svg width="280" height="80"><rect x="5" y="10" width="45" height="55"/>' +
      '<text x="10" y="45">Extends outside</text></svg>', (mode) => mode === 'print' ? [] : ['diagram labels']],
    'diagram caption': ['text {font:24px monospace}',
      '<svg width="280" height="100"><rect x="85" y="10" width="55" height="38"/>' +
      '<text x="112" y="60" text-anchor="middle">Caption</text></svg>', () => []],
    'anchored diagram label': ['svg {display:block} text {font:16px monospace}',
      '<svg width="280" height="100"><rect x="100" y="30" width="80" height="55"/>' +
      '<text x="140" y="31" text-anchor="middle">Escaping label</text></svg>' +
      '<svg width="280" height="100"><rect x="100" y="30" width="80" height="55"/>' +
      '<text x="170" y="31" text-anchor="end">Escaping label</text></svg>',
      (mode) => mode === 'print' ? [] : ['diagram labels', 'diagram labels']],
    'diagram edge': ['', '<svg width="140" height="60"><text x="120" y="25">Edge label</text></svg>',
      (mode) => mode === 'print' ? [] : ['diagram labels']],
    'scaled diagram': ['text {font:20px monospace}', '<svg width="50" height="30" viewBox="0 0 100 60">' +
      '<rect width="38" height="45"/><text x="5" y="29">AB</text></svg>', () => []],
    'broken images': ['', '<img src="data:image/png,broken" alt="Broken">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'lazy image': ['img {margin-top:4000px}', '<img loading="lazy" width="32" height="32" src="fixture.svg">',
      () => []],
    'broken lazy image': ['img {margin-top:4000px}',
      '<img loading="lazy" width="32" height="32" src="missing-lazy.svg">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'aborted asset': ['', `<script>
      const controller = new AbortController();
      fetch('fixture.svg', { signal: controller.signal }).catch(() => {});
      setTimeout(() => controller.abort(), 100);
      </script>`, () => []],
    'missing asset': ['', '<link rel="stylesheet" href="missing.css">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'external request': ['', '<img hidden src="https://layout-fixture.invalid/image.svg">',
      () => ['external request']],
    'external popup': ['', '<script>window.open("https://layout-fixture.invalid/popup");</script>',
      () => ['external request']],
    'external socket': ['', '<script>new WebSocket("wss://layout-fixture.invalid/socket");</script>',
      () => ['external request']],
    'optional font': ['@font-face {font-family: Fixture; src:url("fixture.woff2"); font-display:optional}' +
      'p {font:20px Fixture, monospace; width:90px; white-space:nowrap; border:1px solid}', '<p>iiiiiiiiii</p>', () => []],
    'platform font alias': ['@font-face {font-family: "Platform Alias"; src:local("Layout Fixture Font Absent")}' +
      '@font-face {font-family: Fixture; src:url("dark-font.woff2")} p {font-family:Fixture,"Platform Alias",sans-serif}',
      "<p>A bundled font with a system fallback 🫠</p><script>document.fonts.load('16px \"Platform Alias\"').catch(() => {});</script>",
      () => []],
    'fonts not loaded': ['@font-face {font-family: Broken; src:url("data:font/woff2,broken"); font-display:optional}' +
      'p {font-family:Broken, serif}', '<p>Needs the declared font</p>', () => ['fonts not loaded']],
    'font error on first measurement': [overlap, paragraphs + onVisit('first-twice-font', failFontOn('first')),
      () => ['fonts not loaded', 'overlap']],
    'font error on confirmation': [overlap, paragraphs + onVisit('repeat-font', failFontOn('repeat')),
      () => ['fonts not loaded', 'overlap']],
    'script errors': ['', '<script>throw new Error("Fixture script error");</script>',
      (mode) => mode === 'print' ? [] : ['script errors']],
    'first load only': [overlap, `<p>Permanent text</p><script>
      fetch('first-load.txt?' + [innerWidth, matchMedia('(prefers-color-scheme:dark)').matches,
        localStorage.getItem('opos-reader')].join('-')).then((response) => response.text()).then((value) => {
        if (value === 'first') document.querySelector('main').insertAdjacentHTML('beforeend', '<p>Transient text</p>');
      });
      </script>`, () => []],
    'stable layout identity': [overlap +
      'p {font:16px sans-serif} p.viewport {top:30px; left:-10px}' +
      'section {margin-top:60px; width:40px; outline:1px solid; white-space:nowrap}' +
      'text {font:16px monospace}', '<p><span>First block</span></p><p><span>Second block</span></p>' +
      '<p class="viewport"><span>Outside viewport</span></p>' +
      '<section><span>Text outside the outline</span></section><svg width="280" height="80">' +
      '<rect x="5" y="10" width="45" height="55"/><text x="10" y="45"><tspan>Extends outside</tspan></text></svg>' +
      onVisit('identity', `if (visit === 'repeat') {
        document.querySelector('main').insertAdjacentHTML('afterbegin',
          '<p hidden></p><p class="viewport" hidden></p><section hidden></section>');
        document.querySelector('svg').insertAdjacentHTML('afterbegin', '<text display="none"></text>');
      }`), (mode) => ['overlap', 'overflow', 'overflow', ...(mode === 'print' ? [] : ['diagram labels'])]],
    'duplicate overlap identity': ['section {position:relative; height:60px}' + overlap +
      'p {font:16px sans-serif} .separate p + p {top:30px}',
      `<section id="permanent">${paragraphs}</section><section id="first">${paragraphs}</section>
      <section id="repeat">${paragraphs}</section>` +
      onVisit('duplicates', `document.getElementById(visit === 'first' ? 'repeat' : 'first').className = 'separate';`),
      () => ['overlap']],
    'duplicate overflow identity': ['section {white-space:nowrap; outline:1px solid}',
      '<section>Text outside the outline</section>'.repeat(3) +
      onVisit('duplicate-boxes', `const boxes = document.querySelectorAll('section');
        boxes[0].style.width = '40px';
        boxes[visit === 'first' ? 1 : 2].style.width = '40px';`),
      () => ['overflow']],
    'console error': ['', '<script>console.error("Fixture console error");</script>',
      (mode) => mode === 'print' ? [] : ['script errors']],
    'reader mode': ['', '<script>delete document.documentElement.dataset.reader;</script>',
      (mode) => mode === 'reader' ? ['reader mode'] : []],
    'color scheme': [':root {color-scheme:light !important}', '<p>Forced light</p>',
      (mode, theme) => theme === 'dark' ? ['color scheme'] : []],
    'color scheme capture': ['', '<picture><source data-light-capture media="not all" srcset="fixture.svg">' +
      '<img src="dark.svg"></picture>', (mode, theme) =>
      mode !== 'print' && theme === 'light' ? ['color scheme'] : []],
    'responsive capture': ['', '<picture><source media="(prefers-color-scheme: light)" ' +
      'srcset="fixture.svg 1x, dark.svg 2x"><img src="dark.svg"></picture>', () => []],
    'responsive light sources': ['', '<picture>' +
      '<source media="(prefers-color-scheme: light) and (min-width: 768px)" srcset="wide.svg">' +
      '<source media="(prefers-color-scheme: light)" type="image/x-layout-unsupported" srcset="wide.svg">' +
      '<source media="(prefers-color-scheme: light)" srcset="fixture.svg"><img src="dark.svg"></picture>', () => []],
    'typed light source': ['', '<picture><source media="(prefers-color-scheme: light)" ' +
      'type="image/svg+xml" srcset="fixture.svg"><img src="dark.svg"></picture>', () => []],
    'unsupported light source': ['', '<picture><source media="(prefers-color-scheme: light)" ' +
      'type="image/x-layout-unsupported" srcset="fixture.svg"><img src="dark.svg"></picture>', (mode, theme) =>
      mode !== 'print' && theme === 'light' ? ['color scheme'] : []],
    'unmarked capture regression': ['', '<picture><source media="(prefers-color-scheme: light) and (min-width: 4096px)" ' +
      'srcset="fixture.svg 1x"><img src="dark.svg"></picture>', (mode, theme) =>
      mode !== 'print' && theme === 'light' ? ['color scheme'] : []],
    'dark capture regression': ['', '<picture><source data-light-capture media="all" ' +
      'srcset="fixture.svg 1x"><img src="dark.svg"></picture>', (mode, theme) =>
      mode !== 'print' && theme === 'dark' ? ['color scheme'] : []],
    'action overlap': ['a {position:absolute; top:0}', '<a class="action">First action</a><a class="action">Second action</a>',
      () => ['overlap']],
    animation: ['@keyframes shift {from,to {transform:translateY(-40px)}}' +
      'p {margin:0; height:40px} p + p {animation:shift 1s infinite}', paragraphs, () => []],
    'large text': ['html,body {margin:0} div {position:absolute; width:calc(100vw - 20px + 1rem); height:2px}', '<div></div>',
      (mode) => mode === 'large-text' ? ['horizontal scroll'] : []],
    'large text diagram': ['text {font:1rem monospace}',
      '<svg width="120" height="70"><text x="10" y="40">Ten glyphs</text></svg>',
      (mode) => mode === 'large-text' ? ['diagram labels'] : []],
  };
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'site-layout-'));
  try {
    await fs.copyFile(path.join(__dirname, '../../site/assets/fonts/inter_regular.woff2'),
      path.join(directory, 'fixture.woff2'));
    await fs.copyFile(path.join(directory, 'fixture.woff2'), path.join(directory, 'dark-font.woff2'));
    await fs.writeFile(path.join(directory, 'fixture.svg'),
      '<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32"><rect width="32" height="32"/></svg>');
    await fs.copyFile(path.join(directory, 'fixture.svg'), path.join(directory, 'dark.svg'));
    await fs.copyFile(path.join(directory, 'fixture.svg'), path.join(directory, 'wide.svg'));
    for (const [name, [css, body]] of Object.entries(fixtures)) {
      await fs.writeFile(path.join(directory, name + '.html'), `<!doctype html>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Layout fixture</title><link rel="icon" href="data:,"><style>:root {color-scheme:light} @media (prefers-color-scheme:dark) {:root {color-scheme:dark}} ${css}</style>
<script>if (localStorage.getItem('opos-reader') === 'true') document.documentElement.dataset.reader = '';</script>
<main>${body}</main>`);
    }
    const results = await checkSite(directory, {
      screenWidths: [320], largeText: true, evidence: path.join(directory, 'evidence'), slowAssets: new Set(['fixture.svg', 'fixture.woff2']),
    });
    if (!results) return;
    printResults(results);
    const expectedStates = Object.keys(fixtures).flatMap((name) => [
      '320 light standard', '320 dark standard', '320 light reader', '320 dark reader',
      '794 light print', '375 light large-text', '1280 light large-text',
    ].map((state) => `${name}.html ${state}`)).sort();
    const actualStates = results.map(({ name, width, colorScheme, mode }) =>
      `${name} ${width} ${colorScheme} ${mode}`).sort();
    if (JSON.stringify(actualStates) !== JSON.stringify(expectedStates)) {
      console.error('self-test failed: fixture page states differ from the expected matrix');
      process.exitCode = 1;
    }
    for (const { name, width, colorScheme, mode, findings, warnings } of results) {
      const expected = fixtures[path.basename(name, '.html')][2](mode, colorScheme).sort();
      if (name === 'first load only.html' && (warnings.length !== 1 || warnings[0].check !== 'overlap')) {
        console.error(`self-test failed: expected one transient overlap at ${width}px in ${colorScheme} ${mode}`);
        process.exitCode = 1;
      }
      const actual = findings.map(({ check }) => check).sort();
      if (JSON.stringify(actual) !== JSON.stringify(expected)) {
        console.error(`self-test failed: ${name} at ${width}px in ${colorScheme} ${mode}, expected [${expected}], got [${actual}]`);
        process.exitCode = 1;
      }
    }
    const evidenceDir = path.join(directory, 'evidence');
    const evidenceRows = (await fs.readFile(path.join(evidenceDir, 'findings.tsv'), 'utf8')).trim().split('\n');
    const expectedEvidence = results.reduce((count, state) => count + state.findings.length, 0);
    if (evidenceRows.length !== expectedEvidence || (await fs.readdir(evidenceDir)).length !== expectedEvidence + 1) {
      console.error('self-test failed: the evidence index and crops do not cover the confirmed findings');
      process.exitCode = 1;
    }
    if (!process.exitCode) console.log('site layout self-test passed');
  } finally {
    await fs.rm(directory, { recursive: true, force: true });
  }
}

async function main() {
  const { values } = parseArgs({
    options: {
      site: { type: 'string' },
      'large-text': { type: 'boolean' },
      'evidence': { type: 'string' },
      'self-test': { type: 'boolean' },
    },
  });
  if (values['self-test']) {
    await selfTest();
    return;
  }
  const results = await checkSite(values.site ?? path.join(__dirname, '../../site'), {
    largeText: values['large-text'], evidence: values.evidence,
  });
  if (results && printResults(results)) process.exitCode = 1;
}

main().catch((error) => {
  console.error('site layout: ' + error.message.replace(/http:\/\/127\.0\.0\.1:\d+/g, '').replace(/\s+/g, ' '));
  process.exitCode = 1;
});
