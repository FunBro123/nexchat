const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const test = require("node:test");

const html = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const start = html.indexOf("function initThemePicker(){");
const end = html.indexOf("\ninitLandingMotion();", start);
assert.ok(start >= 0 && end > start, "initThemePicker must exist in the web client");
const themePickerSource = html.slice(start, end);

function makePicker() {
  const listeners = new Map();
  return {
    value: "",
    addEventListener(type, callback) { listeners.set(type, callback); },
    change(value) {
      this.value = value;
      listeners.get("change")?.();
    }
  };
}

function createThemeHarness(savedTheme = "system", prefersDark = true) {
  const css = {};
  const root = {
    dataset: {},
    style: {
      colorScheme: "",
      setProperty(name, value) { css[name] = value; }
    }
  };
  const pickers = {
    "theme-choice": makePicker(),
    "app-theme-choice": makePicker()
  };
  const meta = { content: "" };
  const listeners = [];
  const media = {
    matches: prefersDark,
    addEventListener(type, callback) { listeners.push(callback); },
    addListener(callback) { listeners.push(callback); }
  };
  let stored = savedTheme;
  const document = {
    documentElement: root,
    getElementById(id) { return pickers[id] || null; },
    querySelector(selector) { return selector === 'meta[name="theme-color"]' ? meta : null; }
  };
  const window = { matchMedia: () => media };
  const localStorage = {
    getItem() { return stored; },
    setItem(_key, value) { stored = value; }
  };
  vm.runInNewContext(themePickerSource + "\ninitThemePicker();", { document, window, localStorage });
  return { root, css, pickers, meta, media, listeners, get stored() { return stored; } };
}

test("system theme applies the operating-system dark preference", () => {
  const h = createThemeHarness("system", true);
  assert.equal(h.root.dataset.theme, "dark");
  assert.equal(h.root.style.colorScheme, "dark");
  assert.equal(h.css["--bg"], "#090711");
  assert.equal(h.meta.content, "#0b1020");
  assert.equal(h.pickers["theme-choice"].value, "system");
  assert.equal(h.pickers["app-theme-choice"].value, "system");
});

test("choosing light updates both selectors and all light theme tokens", () => {
  const h = createThemeHarness("dark", true);
  h.pickers["theme-choice"].change("light");
  assert.equal(h.stored, "light");
  assert.equal(h.root.dataset.theme, "light");
  assert.equal(h.root.style.colorScheme, "light");
  assert.equal(h.css["--bg"], "#f4f7fc");
  assert.equal(h.css["--panel"], "#ffffff");
  assert.equal(h.css["--text"], "#172338");
  assert.equal(h.meta.content, "#f7f9fc");
  assert.equal(h.pickers["app-theme-choice"].value, "light");
});

test("choosing dark updates the CSS palette", () => {
  const h = createThemeHarness("light", false);
  h.pickers["app-theme-choice"].change("dark");
  assert.equal(h.stored, "dark");
  assert.equal(h.root.dataset.theme, "dark");
  assert.equal(h.css["--panel"], "#141020");
  assert.equal(h.css["--purple"], "#8a5cff");
  assert.equal(h.pickers["theme-choice"].value, "dark");
});

test("system preference changes update the page while system mode is selected", () => {
  const h = createThemeHarness("system", true);
  h.media.matches = false;
  for (const listener of h.listeners) listener();
  assert.equal(h.root.dataset.theme, "light");
  assert.equal(h.css["--bg"], "#f4f7fc");
});
