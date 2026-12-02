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
const motion = matchMedia("screen and (prefers-reduced-motion: no-preference)");

function skipPageTransition(event, activation) {
  if (!event.viewTransition || !activation) return;
  if (activation.navigationType !== "push" ||
      new URL(activation.entry.url).hash || !motion.matches) {
    event.viewTransition.skipTransition();
  }
}

addEventListener("pageswap", event => skipPageTransition(event, event.activation));
addEventListener("pagereveal", event => skipPageTransition(event, window.navigation?.activation));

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
    control.addEventListener("click", async () => {
      if (!reader) {
        await document.fonts.load('1rem "Atkinson Hyperlegible"').catch(() => {});
      }
      const top = control.getBoundingClientRect().top;
      reader = !reader;
      preference("opos-reader", String(reader));
      root.toggleAttribute("data-reader", reader);
      for (const button of readerControls) button.setAttribute("aria-pressed", reader);
      window.scrollBy(0, control.getBoundingClientRect().top - top);
    });
  }

  root.classList.add("motion-ready");
  if (!("IntersectionObserver" in window)) return;

  const reveal = new IntersectionObserver(entries => {
    let index = 0;
    for (const { target, isIntersecting } of entries) {
      if (!isIntersecting) continue;
      reveal.unobserve(target);
      if (!motion.matches || document.hidden || index === 6) continue;
      target.style.setProperty("--reveal-index", index++);
      target.classList.add("revealing");
    }
  });
  if (motion.matches) {
    const targets = document.querySelectorAll(
      "main > .block, main > :is(.prose, .split) > :is(section, details, figure, div)"
    );
    for (const target of targets) {
      if (target.getBoundingClientRect().top >= innerHeight) reveal.observe(target);
    }
  }

  const board = document.querySelector(".scoreboard .board");
  if (!board) return;
  let onScreen = false;
  function updatePlayback() {
    board.classList.toggle("running", motion.matches);
    board.classList.toggle("playing", motion.matches && onScreen && !document.hidden);
  }
  updatePlayback();
  const observer = new IntersectionObserver(([entry]) => {
    onScreen = entry.isIntersecting;
    updatePlayback();
  });
  observer.observe(board);
  document.addEventListener("visibilitychange", updatePlayback);
  motion.addEventListener("change", updatePlayback);
});
