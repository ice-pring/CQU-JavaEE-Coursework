import { readFileSync } from "node:fs";
import vm from "node:vm";
import test from "node:test";
import assert from "node:assert/strict";

const source = readFileSync(
  new URL("../src/main/webapp/assets/auth-scene.js", import.meta.url),
  "utf8",
);

// 无WebGL的真实入口仍需管理SVG动效，避免低配置设备丢失前景和暂停行为。
function scene(reduce = false) {
  const documentEvents = new Map(),
    windowEvents = new Map(),
    mediaEvents = new Map();
  const classes = new Set();
  const svg = {
    paused: false,
    pauseAnimations() {
      this.paused = true;
    },
    unpauseAnimations() {
      this.paused = false;
    },
  };
  const reduced = {
    matches: reduce,
    addEventListener: (type, callback) => mediaEvents.set(type, callback),
  };
  const canvas = { getContext: () => null };
  const document = {
    hidden: false,
    body: {
      classList: {
        toggle(name, enabled) {
          if (enabled) classes.add(name);
          else classes.delete(name);
        },
      },
    },
    querySelector: (selector) =>
      selector === "[data-auth-fluid]"
        ? canvas
        : selector === ".auth-orbit-svg"
          ? svg
          : {},
    addEventListener: (type, callback) => documentEvents.set(type, callback),
  };
  const window = {
    matchMedia: (query) =>
      query.includes("reduced-motion") ? reduced : { matches: false },
    addEventListener: (type, callback) => windowEvents.set(type, callback),
  };
  vm.runInNewContext(source, { document, window });
  return {
    svg,
    classes,
    reduce(value) {
      reduced.matches = value;
      mediaEvents.get("change")();
    },
    hidden(value) {
      document.hidden = value;
      documentEvents.get("visibilitychange")();
    },
    page(type) {
      windowEvents.get(type)();
    },
  };
}

test("无WebGL时保留SVG动效，登录页可使用静态背景", () => {
  const view = scene();
  assert.equal(view.svg.paused, false);
  assert.equal(view.classes.has("auth-motion-paused"), false);
});
test("减少动态效果偏好及其切换同步暂停前景", () => {
  const view = scene(true);
  assert.equal(view.svg.paused, true);
  assert.equal(view.classes.has("auth-motion-paused"), true);
  view.reduce(false);
  assert.equal(view.svg.paused, false);
});
test("隐藏页面与减少动态效果共同决定恢复时机", () => {
  const view = scene();
  view.hidden(true);
  view.reduce(true);
  view.hidden(false);
  assert.equal(view.svg.paused, true);
  view.reduce(false);
  assert.equal(view.svg.paused, false);
});
test("浏览器历史恢复时继续遵守页面可见性", () => {
  const view = scene();
  view.page("pagehide");
  assert.equal(view.svg.paused, true);
  view.hidden(true);
  view.page("pageshow");
  assert.equal(view.svg.paused, true);
  view.hidden(false);
  assert.equal(view.svg.paused, false);
});
