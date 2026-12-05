const root = document.documentElement;
const themes = ["system", "light", "dark"];
const themeColors = [...document.querySelectorAll('meta[name="theme-color"]')].map(
  meta => [meta, meta.getAttribute("media") || ""]
);

function preference(key, value) {
  try {
    if (value === undefined) return localStorage.getItem(key);
    localStorage.setItem(key, value);
  } catch {
    // Preferences still apply for this page when storage is unavailable.
  }
  return null;
}

let theme = preference("opos-theme");
if (!themes.includes(theme)) theme = "system";
let reader = preference("opos-reader") === "true";
const readerSizes = ["1", "2", "3"];
let readerSize = readReaderSize();

function readReaderSize() {
  const saved = readerSizes.indexOf(preference("opos-reader-size"));
  return saved < 0 ? 0 : saved;
}

function applyTheme() {
  if (theme === "system") delete root.dataset.theme;
  else root.dataset.theme = theme;
  for (const [meta, systemMedia] of themeColors) {
    meta.setAttribute("media", theme === "system" ? systemMedia : systemMedia.includes(theme) ? "all" : "not all");
  }
}

function applyReader() {
  root.toggleAttribute("data-reader", reader);
  root.dataset.readerSize = readerSizes[readerSize];
}

applyTheme();
applyReader();
function openLinkedDisclosure() {
  if (!location.hash) return;
  let id;
  try {
    id = decodeURIComponent(location.hash.slice(1));
  } catch {
    return;
  }
  const target = document.getElementById(id);
  const detail = target?.closest("details");
  if (detail && !detail.open) {
    detail.open = true;
    target.scrollIntoView();
  }
}

document.addEventListener("DOMContentLoaded", () => {
  openLinkedDisclosure();
  addEventListener("hashchange", openLinkedDisclosure);

  const settings = document.querySelector(".mast-settings");
  const themeControl = settings.querySelector("[data-theme-control]");
  const lightCaptures = document.querySelectorAll("[data-light-capture]");
  function updateTheme() {
    applyTheme();
    themeControl.textContent = "Theme: " + theme[0].toUpperCase() + theme.slice(1);
    for (const source of lightCaptures) {
      source.media = theme === "system" ? "print, (prefers-color-scheme: light)" : theme === "light" ? "all" : "print";
    }
  }
  updateTheme();
  themeControl.hidden = false;
  themeControl.addEventListener("click", () => {
    theme = themes[(themes.indexOf(theme) + 1) % themes.length];
    preference("opos-theme", theme);
    updateTheme();
  });

  const readerControl = settings.querySelector("[data-reader-control]");
  const sizeControls = settings.querySelector(".reader-size");
  const sizeButtons = [...sizeControls.querySelectorAll("button")];
  const status = settings.querySelector("[data-reader-status]");
  function updateReader() {
    applyReader();
    readerControl.setAttribute("aria-pressed", String(reader));
    sizeControls.hidden = !reader;
    sizeButtons[0].setAttribute("aria-disabled", String(readerSize === 0));
    sizeButtons[1].setAttribute("aria-disabled", String(readerSize === readerSizes.length - 1));
  }
  updateReader();
  readerControl.hidden = false;
  settings.hidden = false;
  readerControl.addEventListener("click", () => {
    reader = !reader;
    preference("opos-reader", String(reader));
    updateReader();
    status.textContent = reader ? "Reader mode on." : "Reader mode off.";
  });
  for (const button of sizeButtons) {
    button.addEventListener("click", () => {
      if (button.getAttribute("aria-disabled") === "true") return;
      readerSize += Number(button.dataset.readerSize);
      preference("opos-reader-size", readerSizes[readerSize]);
      updateReader();
      status.textContent = "Reading text size " + readerSizes[readerSize] + " of " + readerSizes.length + ".";
    });
  }

  addEventListener("pageshow", event => {
    if (!event.persisted) return;
    const savedTheme = preference("opos-theme");
    const savedReader = preference("opos-reader");
    if (themes.includes(savedTheme)) theme = savedTheme;
    if (savedReader === "true" || savedReader === "false") reader = savedReader === "true";
    readerSize = readReaderSize();
    updateTheme();
    updateReader();
  });

  setupContents();
  setupScrollRegions();
  setupMenu();
  setupSignalTrace();
});

let openedForPrint = [];
addEventListener("beforeprint", () => {
  for (const detail of document.querySelectorAll("details:not([open])")) {
    detail.open = true;
    openedForPrint.push(detail);
  }
});
addEventListener("afterprint", () => {
  for (const detail of openedForPrint) detail.open = false;
  openedForPrint = [];
});

function setupSignalTrace() {
  const panel = document.querySelector("[data-interactive]");
  if (!panel) return;

  const controls = panel.querySelector(".stages");
  const buttons = [...controls.querySelectorAll("button")];
  const readout = panel.querySelector(".stage-list");
  const descriptions = [...readout.querySelectorAll("p")];

  function selectStage(stage) {
    panel.dataset.stage = stage;
    for (const button of buttons) {
      button.setAttribute("aria-pressed", String(button.value === stage));
    }
    for (const description of descriptions) {
      description.hidden = description.id !== stage;
    }
  }

  selectStage(buttons[0].value);
  readout.setAttribute("aria-live", "polite");
  for (const button of buttons) {
    button.addEventListener("click", () => selectStage(button.value));
  }
}

function setupContents() {
  const contents = document.querySelector(".contents");
  if (!contents) return;

  const summary = contents.querySelector("summary");
  const wide = matchMedia("screen and (min-width: 1024px)");
  function setLayout() {
    if (!wide.matches && contents.contains(document.activeElement) &&
        document.activeElement !== summary) {
      summary.focus();
    }
    contents.open = wide.matches;
  }
  setLayout();
  wide.addEventListener("change", setLayout);
}

function setupScrollRegions() {
  const regions = document.querySelectorAll(".code-scroll[tabindex], .results-scroll[tabindex]");
  if (!regions.length) return;

  const overflows = region => region.scrollWidth > region.clientWidth;
  const update = () => {
    for (const region of regions) region.tabIndex = overflows(region) ? 0 : -1;
  };
  const observer = new ResizeObserver(update);
  for (const region of regions) observer.observe(region);
  const results = document.querySelector(".results-scroll");
  if (results) {
    observer.observe(results.querySelector("table"));
    results.addEventListener("focusin", event => {
      if (event.target.matches("td a") && overflows(results)) {
        event.target.scrollIntoView({ block: "nearest", inline: "nearest" });
      }
    });
  }
  update();
  document.fonts.ready.then(update);
  document.fonts.addEventListener("loadingdone", update);
  new MutationObserver(update).observe(root, {
    attributeFilter: ["data-reader", "data-reader-size"],
  });
}

function setupMenu() {
  const nav = document.getElementById("site-nav");
  if (!nav) return;

  const menu = document.createElement("button");
  menu.className = "action mast-menu";
  menu.type = "button";
  menu.textContent = "Menu";
  menu.setAttribute("aria-controls", nav.id);
  menu.setAttribute("aria-expanded", "false");
  nav.before(menu);
  const settings = nav.nextElementSibling;
  const mobile = matchMedia("screen and (width < 1024px)");
  function placeNav() {
    const focused = document.activeElement;
    const focusedLink = nav.contains(focused);
    if (settings && mobile.matches) settings.after(nav);
    else if (settings) menu.after(nav);
    if (focusedLink) {
      const collapsed = mobile.matches && menu.getAttribute("aria-expanded") === "false";
      (collapsed ? menu : focused).focus();
    } else if (focused === menu && !mobile.matches) {
      (nav.querySelector('[aria-current="page"]') || nav.querySelector("a"))?.focus();
    }
  }
  placeNav();
  mobile.addEventListener("change", placeNav);
  function setOpen(open) {
    menu.setAttribute("aria-expanded", String(open));
  }
  menu.addEventListener("click", () => setOpen(menu.getAttribute("aria-expanded") === "false"));
  menu.parentElement.addEventListener("keydown", event => {
    if (event.key !== "Escape" || menu.getAttribute("aria-expanded") !== "true" || !menu.getClientRects().length) return;
    setOpen(false);
    menu.focus();
  });
}
