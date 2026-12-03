const root = document.documentElement;
const themes = ["system", "light", "dark"];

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

function applyTheme() {
  if (theme === "system") delete root.dataset.theme;
  else root.dataset.theme = theme;
}

applyTheme();
root.toggleAttribute("data-reader", reader);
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

  const themeControl = document.querySelector("[data-theme-control]");
  const updateThemeLabel = () => {
    themeControl.textContent = "Theme: " + theme[0].toUpperCase() + theme.slice(1);
  };
  updateThemeLabel();
  themeControl.hidden = false;
  themeControl.addEventListener("click", () => {
    theme = themes[(themes.indexOf(theme) + 1) % themes.length];
    preference("opos-theme", theme);
    applyTheme();
    updateThemeLabel();
  });

  const readerControls = document.querySelectorAll("[data-reader-control]");
  const applyReader = () => {
    root.toggleAttribute("data-reader", reader);
    for (const control of readerControls) control.setAttribute("aria-pressed", String(reader));
  };
  applyReader();
  let loadingReaderFont = false;
  for (const control of readerControls) {
    control.hidden = false;
    control.addEventListener("click", async () => {
      if (loadingReaderFont) return;
      const next = !reader;
      if (next) {
        loadingReaderFont = true;
        try {
          await document.fonts.load('1rem "Atkinson Hyperlegible"');
        } catch {
          // Keep the reading layout available with the fallback font.
        } finally {
          loadingReaderFont = false;
        }
      }
      const top = control.getBoundingClientRect().top;
      reader = next;
      preference("opos-reader", String(reader));
      applyReader();
      window.scrollBy(0, control.getBoundingClientRect().top - top);
    });
  }

  addEventListener("pageshow", event => {
    if (!event.persisted) return;
    const savedTheme = preference("opos-theme");
    const savedReader = preference("opos-reader");
    if (themes.includes(savedTheme)) theme = savedTheme;
    if (savedReader === "true" || savedReader === "false") reader = savedReader === "true";
    applyTheme();
    updateThemeLabel();
    applyReader();
  });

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
  controls.hidden = false;
  readout.setAttribute("aria-live", "polite");
  for (const button of buttons) {
    button.addEventListener("click", () => selectStage(button.value));
  }
}
