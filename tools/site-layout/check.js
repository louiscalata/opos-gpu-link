'use strict';

const fs = require('node:fs/promises');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { parseArgs } = require('node:util');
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

async function serveSite(directory) {
  const root = await fs.realpath(directory);
  const server = http.createServer(async (request, response) => {
    try {
      const pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname);
      if (pathname.startsWith(prefix)) {
        const relative = pathname.slice(prefix.length);
        const file = await fs.realpath(path.resolve(root, relative || 'index.html'));
        if (file.startsWith(root + path.sep)) {
          const content = await fs.readFile(file);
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
  const report = (check, detail) => findings.push({ check, detail });
  const shorten = (value) => value.trim().replace(/\s+/g, ' ').slice(0, 50);
  const describe = (element) => {
    const classes = [...element.classList].map((name) => '.' + name).join('');
    return element.localName + classes + ' ' + JSON.stringify(shorten(element.textContent));
  };
  const px = (value) => value.toFixed(2);
  const visible = (element, box) => box.width > 0 && box.height > 0 &&
    element.checkVisibility({ opacityProperty: true, visibilityProperty: true }) &&
    !element.closest('details:not([open]) > :not(summary)');
  const inOverflowContainer = (element, pattern) => {
    for (let parent = element.parentElement; parent && parent !== document.body; parent = parent.parentElement) {
      if (pattern.test(getComputedStyle(parent).overflow)) return true;
    }
    return false;
  };

  const textSelector = 'p, li, h1, h2, h3, h4, h5, h6, figcaption, pre, dt, dd, summary, th, td, button, header a, svg text';
  const textBlocks = [...document.querySelectorAll(textSelector)]
    .map((element) => ({ element, box: element.getBoundingClientRect() }))
    .filter(({ element, box }) => shorten(element.textContent) && visible(element, box));

  for (const [index, a] of textBlocks.entries()) {
    for (let j = index + 1; j < textBlocks.length; j++) {
      const b = textBlocks[j];
      if (a.element.contains(b.element) || b.element.contains(a.element)) continue;
      const x = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left);
      const y = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (x <= 3 || y <= 3) continue;
      const clips = /auto|scroll|hidden|clip/;
      if (inOverflowContainer(a.element, clips) && inOverflowContainer(b.element, clips)) continue;
      report('overlap', `${describe(a.element)} and ${describe(b.element)} intersect ${px(x)} x ${px(y)} px`);
    }
  }

  const root = document.documentElement;
  for (const element of document.body.querySelectorAll('*')) {
    if (element.namespaceURI !== 'http://www.w3.org/1999/xhtml') continue;
    const { clientWidth, scrollWidth } = element;
    if (scrollWidth - clientWidth <= 2 || !visible(element, element.getBoundingClientRect())) continue;
    const style = getComputedStyle(element);
    if (style.display !== 'inline' && style.overflowX === 'visible') {
      report('overflow', `${describe(element)} scrollWidth=${scrollWidth} clientWidth=${clientWidth}`);
    }
  }

  for (const { element, box } of textBlocks) {
    if (box.right > root.clientWidth && !inOverflowContainer(element, /auto|scroll|hidden|clip/)) {
      report('overflow', `${describe(element)} right=${px(box.right)} viewport=${root.clientWidth}`);
    }
  }
  if (print) return findings;

  if (root.scrollWidth > root.clientWidth) {
    report('horizontal scroll', `html scrollWidth=${root.scrollWidth} clientWidth=${root.clientWidth}`);
  }

  for (const svg of document.querySelectorAll('svg')) {
    const rects = [...svg.querySelectorAll('rect')]
      .filter((rect) => rect.ownerSVGElement === svg)
      .map((rect) => rect.getBoundingClientRect())
      .filter((box) => box.width > 0 && box.height > 0)
      .sort((a, b) => a.width * a.height - b.width * b.height);
    for (const label of svg.querySelectorAll('text')) {
      if (label.ownerSVGElement !== svg) continue;
      const box = label.getBoundingClientRect();
      if (!visible(label, box) || !label.getNumberOfChars()) continue;
      const start = label.getStartPositionOfChar(0).matrixTransform(label.getScreenCTM());
      const rect = rects.find((r) => start.x >= r.left && start.x <= r.right &&
        start.y >= r.top && start.y <= r.bottom);
      if (!rect) continue;
      const left = box.left - rect.left;
      const right = rect.right - box.right;
      const top = box.top - rect.top;
      const bottom = rect.bottom - box.bottom;
      if (left < 4 || right < 4 || top < 2 || bottom < 2) {
        report('diagram labels', `${describe(label)} margins left=${px(left)} right=${px(right)} top=${px(top)} bottom=${px(bottom)} px`);
      }
    }
  }

  for (const img of document.images) {
    if (!img.complete || img.naturalWidth === 0) {
      report('broken images', `${describe(img)} src=${JSON.stringify(img.getAttribute('src'))} complete=${img.complete} naturalWidth=${img.naturalWidth}`);
    }
  }
  return findings;
}

async function checkState(browser, origin, pages, { width, colorScheme, mode }) {
  const print = mode === 'print';
  const context = await browser.newContext({
    viewport: { width, height: 900 },
    colorScheme,
    reducedMotion: 'reduce',
  });
  try {
    if (mode === 'reader') {
      await context.addInitScript(() => localStorage.setItem('opos-reader', 'true'));
    }
    const results = [];
    for (const name of pages) {
      const page = await context.newPage();
      const findings = [];
      const report = (check, detail) => findings.push({ check, detail });
      const sanitize = (value) => value.split(origin).join('').replace(/\s+/g, ' ').trim();
      if (print) {
        await page.emulateMedia({ media: 'print' });
      } else {
        page.on('pageerror', (error) => report('script errors', 'pageerror: ' + sanitize(error.message)));
        page.on('console', (message) => {
          if (message.type() === 'error') report('script errors', 'console: ' + sanitize(message.text()));
        });
        page.on('requestfailed', (request) => {
          if (new URL(request.url()).origin === origin) {
            report('broken images', `${sanitize(request.url())} ${request.failure().errorText}`);
          }
        });
        page.on('response', (response) => {
          if (new URL(response.url()).origin === origin && response.status() >= 400) {
            report('broken images', `${sanitize(response.url())} HTTP ${response.status()}`);
          }
        });
      }
      await page.goto(origin + prefix + encodeURIComponent(name), { waitUntil: 'networkidle' });
      await page.evaluate(() => document.fonts.ready);
      if (!print && await page.locator('img[loading="lazy"]').count()) {
        await page.evaluate(async () => {
          for (let y = 0; y < document.documentElement.scrollHeight; y += innerHeight) {
            scrollTo({ top: y, behavior: 'instant' });
            await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          }
          scrollTo({ top: 0, behavior: 'instant' });
        });
        await page.waitForLoadState('networkidle');
      }
      if (mode === 'reader' && !await page.locator('html[data-reader]').count()) {
        report('reader mode', 'html is missing data-reader');
      }
      findings.push(...await page.evaluate(measureLayout, print));
      await page.close();
      results.push({ name, width, colorScheme, mode, findings });
    }
    return results;
  } finally {
    await context.close();
  }
}

async function checkSite(directory) {
  const pages = (await fs.readdir(directory)).filter((name) => name.endsWith('.html')).sort();
  if (!pages.length) throw new Error('The site directory contains no HTML pages.');
  let browser;
  try {
    browser = await chromium.launch({ channel: 'chrome' });
  } catch {
    console.error('site layout: could not launch system Google Chrome (channel chrome)');
    process.exitCode = 2;
    return;
  }

  try {
    const server = await serveSite(directory);
    try {
      const origin = 'http://127.0.0.1:' + server.address().port;
      const results = [];
      for (const width of widths) {
        for (const colorScheme of ['light', 'dark']) {
          for (const mode of ['standard', 'reader']) {
            results.push(...await checkState(browser, origin, pages, { width, colorScheme, mode }));
          }
        }
      }
      results.push(...await checkState(browser, origin, pages, {
        width: 794, colorScheme: 'light', mode: 'print',
      }));
      return results;
    } finally {
      await new Promise((resolve) => server.close(resolve));
    }
  } finally {
    await browser.close();
  }
}

function printResults(results) {
  const lines = results.flatMap(({ name, width, colorScheme, mode, findings }) =>
    findings.map(({ check, detail }) => `${name} ${width}px ${colorScheme} ${mode} ${check}: ${detail}`));
  for (const line of lines.sort()) console.log(line);
  console.log(`site layout: ${results.length} page states checked, ${lines.length} findings`);
  return lines.length;
}

async function selfTest() {
  const fixtures = {
    clean: ['', '<p>Clean layout</p>'],
    overlap: ['p {position:absolute; top:0; margin:0}', '<p>First block</p><p>Second block</p>'],
    'horizontal scroll': ['html,body {margin:0} div {position:absolute; left:100%; width:20px; height:2px}',
      '<div></div>'],
    overflow: ['section {overflow:hidden} p {width:40px; white-space:nowrap}',
      '<section><p>A line wider than its box</p></section>'],
    'diagram labels': ['', '<svg width="240" height="60"><rect width="80" height="40"/>' +
      '<text x="8" y="25">A label past its box</text></svg>'],
    'broken images': ['', '<img src="data:image/png,broken" alt="Broken">'],
    'script errors': ['', '<script>throw new Error("Fixture script error");</script>'],
  };
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'site-layout-'));
  try {
    for (const [name, [css, body]] of Object.entries(fixtures)) {
      await fs.writeFile(path.join(directory, name + '.html'), `<!doctype html>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Layout fixture</title><link rel="icon" href="data:,"><style>${css}</style>
<script>if (localStorage.getItem('opos-reader') === 'true') document.documentElement.dataset.reader = '';</script>
<main>${body}</main>`);
    }
    const results = await checkSite(directory);
    if (!results) return;
    printResults(results);
    for (const { name, width, mode, findings } of results) {
      const check = path.basename(name, '.html');
      const expected = check !== 'clean' && (mode !== 'print' || ['overlap', 'overflow'].includes(check));
      if (findings.length !== Number(expected) || (expected && findings[0].check !== check)) {
        console.error(`self-test failed: ${name} at ${width}px in ${mode} mode`);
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
      'self-test': { type: 'boolean' },
    },
  });
  if (values['self-test']) {
    await selfTest();
    return;
  }
  const results = await checkSite(values.site ?? path.join(__dirname, '../../site'));
  if (results && printResults(results)) process.exitCode = 1;
}

main().catch((error) => {
  console.error('site layout: ' + error.message.replace(/http:\/\/127\.0\.0\.1:\d+/g, '').replace(/\s+/g, ' '));
  process.exitCode = 1;
});
