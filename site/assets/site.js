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
if (!("onpagereveal" in window)) root.classList.add("entrance");

document.addEventListener("DOMContentLoaded", () => {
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
  for (const control of readerControls) {
    control.setAttribute("aria-pressed", reader);
    control.hidden = false;
    control.addEventListener("click", () => {
      reader = !reader;
      preference("opos-reader", String(reader));
      root.toggleAttribute("data-reader", reader);
      for (const button of readerControls) button.setAttribute("aria-pressed", reader);
    });
  }

  const board = document.querySelector(".scoreboard .board");
  if (!board || !("IntersectionObserver" in window) ||
      matchMedia("(prefers-reduced-motion: reduce)").matches) return;
  const observer = new IntersectionObserver(([entry]) => {
    if (!entry.isIntersecting) return;
    board.classList.add("running");
    observer.disconnect();
  });
  observer.observe(board);
});
