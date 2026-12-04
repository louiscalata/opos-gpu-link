'use strict';

const fs = require('node:fs/promises');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { parseArgs } = require('node:util');
const { setTimeout: delay } = require('node:timers/promises');
const { chromium } = require('playwright-core');

const prefix = '/opos-gpu-link/';
const widths = [320, 375, 768, 1024, 1440];
const mimeTypes = {
  '.css': 'text/css',
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.txt': 'text/plain',
  '.woff2': 'font/woff2',
  '.xml': 'application/xml',
};

async function serveSite(directory, slowAssets) {
  const root = await fs.realpath(directory);
  const server = http.createServer(async (request, response) => {
    try {
      const pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname);
      if (pathname.startsWith(prefix)) {
        const relative = pathname.slice(prefix.length);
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
  const report = (check, detail, box) => findings.push({
    check, detail, crop: box && { left: box.left + scrollX, top: box.top + scrollY,
      right: box.right + scrollX, bottom: box.bottom + scrollY },
  });
  const shorten = (value) => value.trim().replace(/\s+/g, ' ').slice(0, 50);
  const describe = (element) => {
    const classes = [...element.classList].map((name) => '.' + name).join('');
    return element.localName + classes + ' ' + JSON.stringify(shorten(element.textContent));
  };
  const px = (value) => value.toFixed(2);
  const visible = (element, box) => box.width > 0 && box.height > 0 &&
    element.checkVisibility({ opacityProperty: true, visibilityProperty: true }) &&
    (print || !element.closest('details:not([open]) > :not(summary)')) &&
    getComputedStyle(element).clipPath !== 'inset(50%)';
  const clipping = new Map();
  const clips = /^(auto|scroll|hidden|clip)$/;
  function clippedRect(element, box) {
    let { left, top, right, bottom } = box;
    for (let parent = element.parentElement; parent && parent !== document.documentElement;
      parent = parent.parentElement) {
      if (!clipping.has(parent)) {
        const { overflowX, overflowY } = getComputedStyle(parent);
        const x = clips.test(overflowX);
        const y = clips.test(overflowY);
        clipping.set(parent, (x || y) ? { x, y, box: parent.getBoundingClientRect() } : null);
      }
      const clip = clipping.get(parent);
      if (clip?.x) {
        left = Math.max(left, clip.box.left + parent.clientLeft);
        right = Math.min(right, clip.box.left + parent.clientLeft + parent.clientWidth);
      }
      if (clip?.y) {
        top = Math.max(top, clip.box.top + parent.clientTop);
        bottom = Math.min(bottom, clip.box.top + parent.clientTop + parent.clientHeight);
      }
    }
    return right > left && bottom > top ? { left, top, right, bottom } : null;
  }

  const textSelector = 'p, li, h1, h2, h3, h4, h5, h6, figcaption, pre, dt, dd, summary, th, td, button, ' +
    'header a, footer a, main a.action, .device-labels span, .lane > span, svg text';
  const textBlocks = [...document.querySelectorAll(textSelector)].flatMap((element) => {
    const raw = element.getBoundingClientRect();
    if (!shorten(element.textContent) || !visible(element, raw)) return [];
    const box = clippedRect(element, raw);
    return box ? [{ element, box }] : [];
  });

  for (const [index, a] of textBlocks.entries()) {
    for (let j = index + 1; j < textBlocks.length; j++) {
      const b = textBlocks[j];
      if (a.element.contains(b.element) || b.element.contains(a.element)) continue;
      const x = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left);
      const y = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (x <= 3 || y <= 3) continue;
      report('overlap', `${describe(a.element)} and ${describe(b.element)} intersect ${px(x)} x ${px(y)} px`,
        { left: Math.min(a.box.left, b.box.left), top: Math.min(a.box.top, b.box.top),
          right: Math.max(a.box.right, b.box.right), bottom: Math.max(a.box.bottom, b.box.bottom) });
    }
  }

  const root = document.documentElement;
  for (const element of document.body.querySelectorAll('*')) {
    if (element.namespaceURI !== 'http://www.w3.org/1999/xhtml') continue;
    const { clientWidth, scrollWidth } = element;
    if (scrollWidth - clientWidth <= 2 || !visible(element, element.getBoundingClientRect())) continue;
    const style = getComputedStyle(element);
    if (style.display !== 'inline' && style.overflowX === 'visible' &&
        clippedRect(element, element.getBoundingClientRect())) {
      report('overflow', `${describe(element)} scrollWidth=${scrollWidth} clientWidth=${clientWidth}`, element.getBoundingClientRect());
    }
  }

  for (const { element, box } of textBlocks) {
    if (element.namespaceURI === 'http://www.w3.org/1999/xhtml' &&
        (box.left < -0.5 || box.right > root.clientWidth + 0.5)) {
      report('overflow', `${describe(element)} left=${px(box.left)} right=${px(box.right)} viewport=${root.clientWidth}`, box);
    }
  }
  if (print) return findings;

  if (root.scrollWidth > root.clientWidth) {
    const culprit = [...document.body.querySelectorAll('*')].find((element) => {
      const box = element.getBoundingClientRect();
      return box.right >= root.scrollWidth - 0.5 && clippedRect(element, box)?.right >= root.scrollWidth - 0.5;
    });
    report('horizontal scroll', `html scrollWidth=${root.scrollWidth} clientWidth=${root.clientWidth}` +
      (culprit ? ` at ${describe(culprit)}` : ''), culprit?.getBoundingClientRect());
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
      if (!visible(label, box) || !label.getNumberOfChars()) continue;
      const x = (box.left + box.right) / 2;
      const y = (box.top + box.bottom) / 2;
      const rect = rects.find((r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom);
      for (const [edge, bounds, minimumX, minimumY] of [
        ['SVG', svgBox, -0.1, -0.1], ['box', rect, 4, 2],
      ]) {
        if (!bounds) continue;
        const left = (box.left - bounds.left) / scaleX;
        const right = (bounds.right - box.right) / scaleX;
        const top = (box.top - bounds.top) / scaleY;
        const bottom = (bounds.bottom - box.bottom) / scaleY;
        if (left < minimumX || right < minimumX || top < minimumY || bottom < minimumY) {
          report('diagram labels', `${describe(label)} ${edge} margins left=${px(left)} right=${px(right)} top=${px(top)} bottom=${px(bottom)} SVG units`, svgBox);
        }
      }
    }
  }

  for (const img of document.images) {
    if (img.checkVisibility() && (!img.complete || img.naturalWidth === 0)) {
      report('broken images', `${describe(img)} src=${JSON.stringify(img.currentSrc || img.getAttribute('src'))} complete=${img.complete} naturalWidth=${img.naturalWidth}`, img.getBoundingClientRect());
    }
  }
  return findings;
}

async function enableFontSwap(page) {
  return page.evaluate(() => {
    const localOnly = new Map();
    function prepareRules(rules) {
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
        if (rule.cssRules) prepareRules(rule.cssRules);
        if (rule instanceof CSSImportRule && rule.styleSheet) prepareRules(rule.styleSheet.cssRules);
      }
    }
    for (const sheet of document.styleSheets) prepareRules(sheet.cssRules);
    return [...localOnly].filter(([, local]) => local).map(([family]) => family);
  });
}

async function settleImages(page) {
  await page.evaluate(async () => {
    const images = [...document.images].filter((img) => img.checkVisibility());
    await Promise.all(images.map((img) => {
      if (img.loading === 'lazy') img.loading = 'eager';
      return img.decode().catch(() => {});
    }));
  });
}

async function captureFindings(page, findings, directory, state) {
  if (!directory || !findings.length) return;
  const size = await page.evaluate(() => ({
    width: document.documentElement.clientWidth, height: document.documentElement.scrollHeight,
  }));
  for (const [index, { crop }] of findings.entries()) {
    const top = Math.min(size.height - 1, Math.max(0, Math.floor((crop?.top ?? 0) - 24)));
    const bottom = Math.min(size.height, Math.ceil((crop?.bottom ?? 180) + 24));
    const left = Math.min(size.width - 1, Math.max(0, Math.floor((crop?.left ?? 0) - 24)));
    const right = Math.min(size.width, Math.ceil((crop?.right ?? size.width) + 24));
    await page.screenshot({ path: path.join(directory, `${state}-${index + 1}.png`),
      fullPage: true, clip: { x: left, y: top, width: Math.max(1, right - left), height: Math.max(1, bottom - top) },
    });
  }
}

async function checkState(browser, origin, pages, { width, colorScheme, mode }, evidence) {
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

    let findings;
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

    const results = [];
    for (const name of pages) {
      findings = [];
      const page = await context.newPage();
      if (print) await page.emulateMedia({ media: 'print' });
      const consoleErrors = [];
      const failed = new Set();
      const badResponses = new Set();
      page.on('pageerror', (error) => {
        if (!print) report('script errors', 'pageerror: ' + sanitize(error.message));
      });
      page.on('console', (message) => {
        if (!print && message.type() === 'error') consoleErrors.push(message);
      });
      page.on('requestfailed', (request) => {
        failed.add(request.url());
        if (!print && local(request.url()) && !badResponses.has(request)) {
          report('broken images', `${sanitize(request.url())} ${request.failure()?.errorText ?? 'failed'}`);
        }
      });
      page.on('response', (response) => {
        if (!print && local(response.url()) && response.status() >= 400) {
          failed.add(response.url());
          badResponses.add(response.request());
          report('broken images', `${sanitize(response.url())} HTTP ${response.status()}`);
        }
      });

      let fontErrors;
      for (let attempt = 0; attempt < 2; attempt++) {
        findings.length = 0;
        consoleErrors.length = 0;
        failed.clear();
        badResponses.clear();
        await page.goto(origin + prefix + encodeURIComponent(name), { waitUntil: 'load' });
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
        await page.waitForLoadState('networkidle');
        fontErrors = await page.evaluate(async (localOnly) => {
          document.documentElement.getBoundingClientRect();
          await document.fonts.ready;
          return [...document.fonts].filter((face) => face.status === 'error' &&
            !localOnly.includes(face.family.replace(/^["']|["']$/g, '').toLowerCase()))
            .map((face) => `${face.family} ${face.style} ${face.weight}`).sort();
        }, localOnly);
        if (!fontErrors.length) break;
      }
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
          for (const source of document.querySelectorAll('picture > source[data-light-capture]')) {
            const img = source.parentElement.querySelector('img');
            if (!img || !img.checkVisibility()) continue;
            const expected = colorScheme === 'light' ? source.getAttribute('srcset') : img.getAttribute('src');
            if (expected && img.currentSrc && img.currentSrc !== new URL(expected, document.baseURI).href) {
              result.push(['color scheme', `expected capture ${expected}, selected ${img.currentSrc}`]);
            }
          }
          return result;
        }, { colorScheme, reader: mode === 'reader' });
        for (const [check, detail] of stateFindings) report(check, sanitize(detail));
      }
      if (!fontErrors.length) {
        for (const finding of await page.evaluate(measureLayout, print)) {
          findings.push({ ...finding, detail: sanitize(finding.detail) });
        }
      }
      const measured = [...findings];
      await captureFindings(page, measured, evidence, `${name}-${width}-${colorScheme}-${mode}`);
      results.push({ name, width, colorScheme, mode, findings: measured });
      await Promise.all(context.pages().map((openPage) => openPage.close()));
    }
    return results;
  } finally {
    await context.close();
  }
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
    const results = [];
    const workers = await Promise.allSettled(Array.from({ length: 4 }, async () => {
      while (states.length) {
        results.push(...await checkState(browser, origin, pages, states.shift(), evidence));
      }
    }));
    const failure = workers.find((worker) => worker.status === 'rejected');
    if (failure) throw failure.reason;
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
  for (const line of lines.sort()) console.log(line);
  console.log(`site layout: ${results.length} page states checked, ${lines.length} findings`);
  return lines.length;
}

async function selfTest() {
  const overlap = 'p {position:absolute; top:0; margin:0}';
  const paragraphs = '<p>First block</p><p>Second block</p>';
  const fixtures = {
    clean: ['.clip {position:relative; overflow:auto; width:75px} .clip p {margin:0; width:200px}' +
      '.neighbor {position:absolute; left:95px; top:8px; margin:0}' +
      'details p {position:absolute; top:0; margin:0} .sr-only {position:absolute; top:0; clip-path:inset(50%)}',
      '<div class="clip"><p><a class="action">Long scrollable text</a></p></div>' +
      '<p class="neighbor">Outside the scroller</p><details><summary>Closed</summary>' +
      paragraphs + '</details><button class="sr-only">Hidden</button>', () => []],
    overlap: [overlap, paragraphs, () => ['overlap']],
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
    overflow: ['section {overflow:hidden} p {width:40px; white-space:nowrap}',
      '<section><p>A line wider than its box</p></section>', () => ['overflow']],
    'left edge': ['p {position:relative; left:-20px; width:100px}', '<p>Outside</p>', () => ['overflow']],
    'diagram labels': ['', '<svg width="280" height="80"><rect x="100" y="10" width="80" height="55"/>' +
      '<text x="140" y="45" text-anchor="middle">A label past its box</text></svg>',
      (mode) => mode === 'print' ? [] : ['diagram labels']],
    'diagram edge': ['', '<svg width="140" height="60"><text x="120" y="25">Edge label</text></svg>',
      (mode) => mode === 'print' ? [] : ['diagram labels']],
    'scaled diagram': ['text {font:20px monospace}', '<svg width="50" height="30" viewBox="0 0 100 60">' +
      '<rect width="34" height="45"/><text x="5" y="29">AB</text></svg>', () => []],
    'broken images': ['', '<img src="data:image/png,broken" alt="Broken">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'lazy image': ['img {margin-top:4000px}', '<img loading="lazy" width="32" height="32" src="fixture.svg">',
      () => []],
    'broken lazy image': ['img {margin-top:4000px}',
      '<img loading="lazy" width="32" height="32" src="data:image/png,broken">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'missing asset': ['', '<link rel="stylesheet" href="missing.css">',
      (mode) => mode === 'print' ? [] : ['broken images']],
    'external request': ['', '<img hidden src="https://layout-fixture.invalid/image.svg">',
      () => ['external request']],
    'external popup': ['', '<script>window.open("https://layout-fixture.invalid/popup");</script>',
      () => ['external request']],
    'optional font': ['@font-face {font-family: Fixture; src:url("fixture.woff2"); font-display:optional}' +
      'p {font:20px Fixture, monospace; width:90px; white-space:nowrap}', '<p>iiiiiiiiii</p>', () => []],
    'platform font alias': ['@font-face {font-family: "Platform Alias"; src:local("Layout Fixture Font Absent")}' +
      '@font-face {font-family: Fixture; src:url("dark-font.woff2")} p {font-family:Fixture,"Platform Alias",sans-serif}',
      "<p>A bundled font with a system fallback 🫠</p><script>document.fonts.load('16px \"Platform Alias\"').catch(() => {});</script>",
      () => []],
    'fonts not loaded': ['@font-face {font-family: Broken; src:url("data:font/woff2,broken"); font-display:optional}' +
      'p {font-family:Broken, serif}', '<p>Needs the declared font</p>', () => ['fonts not loaded']],
    'script errors': ['', '<script>throw new Error("Fixture script error");</script>',
      (mode) => mode === 'print' ? [] : ['script errors']],
    'console error': ['', '<script>console.error("Fixture console error");</script>',
      (mode) => mode === 'print' ? [] : ['script errors']],
    'reader mode': ['', '<script>delete document.documentElement.dataset.reader;</script>',
      (mode) => mode === 'reader' ? ['reader mode'] : []],
    'color scheme': [':root {color-scheme:light !important}', '<p>Forced light</p>',
      (mode, theme) => theme === 'dark' ? ['color scheme'] : []],
    'color scheme capture': ['', '<picture><source data-light-capture media="not all" srcset="fixture.svg">' +
      '<img src="dark.svg"></picture>', (mode, theme) =>
      mode !== 'print' && theme === 'light' ? ['color scheme'] : []],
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
    for (const [name, [css, body]] of Object.entries(fixtures)) {
      await fs.writeFile(path.join(directory, name + '.html'), `<!doctype html>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Layout fixture</title><link rel="icon" href="data:,"><style>:root {color-scheme:light} @media (prefers-color-scheme:dark) {:root {color-scheme:dark}} ${css}</style>
<script>if (localStorage.getItem('opos-reader') === 'true') document.documentElement.dataset.reader = '';</script>
<main>${body}</main>`);
    }
    const results = await checkSite(directory, {
      screenWidths: [320], largeText: true, slowAssets: new Set(['fixture.svg', 'fixture.woff2']),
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
    for (const { name, width, colorScheme, mode, findings } of results) {
      const expected = fixtures[path.basename(name, '.html')][2](mode, colorScheme);
      const actual = findings.map(({ check }) => check).sort();
      if (JSON.stringify(actual) !== JSON.stringify(expected)) {
        console.error(`self-test failed: ${name} at ${width}px in ${colorScheme} ${mode}, expected [${expected}], got [${actual}]`);
        process.exitCode = 1;
      }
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
