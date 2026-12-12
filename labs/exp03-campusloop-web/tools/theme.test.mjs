import { readFileSync } from "node:fs";
import vm from "node:vm";
import test from "node:test";
import assert from "node:assert/strict";

const source = readFileSync(
  new URL("../src/main/webapp/assets/theme.js", import.meta.url),
  "utf8",
);

// 运行真实头部脚本，验证首屏偏好及系统／跨页事件；菜单操作另在浏览器验收。
function page({ preference = null, dark = false, blocked = false } = {}) {
  let stored = preference;
  const root = { dataset: {} },
    meta = {};
  const systemEvents = new Map(),
    windowEvents = new Map();
  const media = {
    matches: dark,
    addEventListener: (type, handler) => systemEvents.set(type, handler),
  };
  const document = {
    documentElement: root,
    querySelector: () => meta,
    addEventListener: () => {},
  };
  const window = {
    matchMedia: () => media,
    addEventListener: (type, handler) => windowEvents.set(type, handler),
  };
  const localStorage = {
    getItem: () => {
      if (blocked) throw new Error("storage disabled");
      return stored;
    },
  };
  vm.runInNewContext(source, { document, window, localStorage });
  return {
    root,
    meta,
    system(value) {
      media.matches = value;
      systemEvents.get("change")();
    },
    storage(value, key = "campusloop.theme") {
      stored = value;
      windowEvents.get("storage")({ key });
    },
  };
}

test("首次访问在首屏跟随系统深色", () => {
  const view = page({ dark: true });
  assert.equal(view.root.dataset.theme, "dark");
  assert.equal(view.root.dataset.themePreference, "system");
});
test("显式浅色优先于系统深色", () =>
  assert.equal(
    page({ preference: "light", dark: true }).root.dataset.theme,
    "light",
  ));
test("显式深色优先于系统浅色", () =>
  assert.equal(page({ preference: "dark" }).root.dataset.theme, "dark"));
test("未知历史值回到跟随系统", () =>
  assert.equal(
    page({ preference: "old-invalid", dark: true }).root.dataset.theme,
    "dark",
  ));
test("跟随模式响应系统的双向变化", () => {
  const view = page();
  view.system(true);
  assert.equal(view.root.dataset.theme, "dark");
  view.system(false);
  assert.equal(view.root.dataset.theme, "light");
});
test("显式选择在系统改变后保持", () => {
  const view = page({ preference: "light" });
  view.system(true);
  assert.equal(view.root.dataset.theme, "light");
});
test("同源其他标签页的选择同步", () => {
  const view = page();
  view.storage("dark");
  assert.equal(view.root.dataset.theme, "dark");
  view.storage("light");
  assert.equal(view.root.dataset.theme, "light");
});
test("清空偏好恢复系统，其他存储键保持现状", () => {
  const view = page({ preference: "dark" });
  view.storage("light", "other.preference");
  assert.equal(view.root.dataset.theme, "dark");
  view.storage(null, null);
  assert.equal(view.root.dataset.themePreference, "system");
  assert.equal(view.root.dataset.theme, "light");
});
test("浏览器关闭本地存储时仍显示系统主题", () =>
  assert.equal(page({ dark: true, blocked: true }).root.dataset.theme, "dark"));

function luminance(hex) {
  const channels = [1, 3, 5]
    .map((index) => parseInt(hex.slice(index, index + 2), 16) / 255)
    .map((value) =>
      value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4,
    );
  return channels[0] * 0.2126 + channels[1] * 0.7152 + channels[2] * 0.0722;
}
test("浅深两套正文、按钮与状态配色达到4.5对比度", () => {
  const css = readFileSync(
    new URL("../src/main/webapp/assets/tokens.css", import.meta.url),
    "utf8",
  );
  const pairs = [
    ["--md-sys-color-on-surface", "--md-sys-color-surface"],
    [
      "--md-sys-color-on-surface-variant",
      "--md-sys-color-surface-container-lowest",
    ],
    ["--md-sys-color-on-primary", "--md-sys-color-primary"],
    ["--md-sys-color-on-primary-container", "--md-sys-color-primary-container"],
    [
      "--md-sys-color-on-secondary-container",
      "--md-sys-color-secondary-container",
    ],
    ["--md-sys-color-on-error-container", "--md-sys-color-error-container"],
    ...["success", "warning", "mint", "peach", "blue", "lavender"].map(
      (role) => [
        `--app-color-on-${role}-container`,
        `--app-color-${role}-container`,
      ],
    ),
  ];
  for (const block of css.matchAll(/:root[^{}]*\{([^}]+)\}/g)) {
    const tokens = Object.fromEntries(
      Array.from(block[1].matchAll(/(--[\w-]+):\s*(#[a-f0-9]+)/g), (match) => [
        match[1],
        match[2],
      ]),
    );
    for (const [foreground, background] of pairs) {
      const values = [
        luminance(tokens[foreground]),
        luminance(tokens[background]),
      ].sort((a, b) => b - a);
      const ratio = (values[0] + 0.05) / (values[1] + 0.05);
      assert.ok(
        ratio >= 4.5,
        `${foreground}/${background}: ${ratio.toFixed(2)}`,
      );
    }
  }
});
