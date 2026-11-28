export type Theme = "light" | "system" | "dark";

const media = window.matchMedia("(prefers-color-scheme: dark)");
const key = "woke-appearance";

export function currentTheme(): Theme {
  const value = localStorage.getItem(key);
  return value === "system" || value === "dark" ? value : "light";
}

function applyTheme() {
  const theme = currentTheme();
  document.documentElement.dataset.theme =
    theme === "system" ? (media.matches ? "dark" : "light") : theme;
}

export function setTheme(theme: Theme) {
  localStorage.setItem(key, theme);
  applyTheme();
}

applyTheme();
media.addEventListener("change", applyTheme);
window.addEventListener("storage", applyTheme);
