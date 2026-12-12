import { readFileSync } from "node:fs";
import vm from "node:vm";
import test from "node:test";
import assert from "node:assert/strict";

const source = readFileSync(
  new URL("../src/main/webapp/assets/auth-panel.js", import.meta.url),
  "utf8",
);
const flush = () => new Promise((resolve) => setImmediate(resolve));

// 请求刻意允许在abort后返回，用于验证迟到响应不会覆盖当前表单。
function environment({ fetchAvailable = true, base = "" } = {}) {
  class Element extends EventTarget {
    attributes = new Map();
    setAttribute(key, value) {
      this.attributes.set(key, value);
    }
    removeAttribute(key) {
      this.attributes.delete(key);
    }
    getAttribute(key) {
      return this.attributes.get(key);
    }
    focus() {
      focused = this;
    }
  }
  class CustomEvent extends Event {
    constructor(type, options = {}) {
      super(type);
      this.detail = options.detail;
    }
  }
  let focused;
  const origin = "http://localhost:8083";
  const document = new Element(),
    window = new Element();
  window.location = { origin, href: origin + base + "/login" };
  const pushes = [],
    replacements = [],
    requests = [];
  window.history = {
    pushState: (_, __, url) => {
      pushes.push(url);
      window.location.href = url;
    },
    replaceState: (_, __, url) => {
      replacements.push(url);
      window.location.href = url;
    },
  };
  function link(path) {
    const item = new Element();
    item.href = new URL(path, origin).href;
    item.closest = () => item;
    return item;
  }
  function makePanel(mode) {
    const panel = new Element();
    panel.mode = mode;
    panel.dataset = { authBase: base };
    panel.title = new Element();
    panel.feedback = new Element();
    panel.feedback.hidden = true;
    panel.feedback.text = new Element();
    panel.feedback.querySelector = () => panel.feedback.text;
    panel.links = ["/login", "/staff-login", "/register"].map((path) =>
      link(base + path),
    );
    panel.querySelectorAll = () => panel.links;
    panel.querySelector = (selector) =>
      selector === "#auth-panel-title" ? panel.title : panel.feedback;
    panel.replaceWith = (next) => {
      assert.equal(current, panel);
      current = next;
      replacementCount++;
    };
    return panel;
  }
  let current = makePanel("student"),
    replacementCount = 0;
  const story = Object.freeze({ canvas: {}, orbit: {} });
  document.querySelector = (selector) =>
    selector === "[data-auth-panel]" ? current : story;
  document.importNode = (node) => node;
  const pages = new Map();
  const fetch = (url, options) =>
    new Promise((resolve, reject) => {
      requests.push({
        url,
        options,
        reject,
        resolve(mode, { ok = true, destination = url, missing = false } = {}) {
          const key = String(pages.size);
          pages.set(key, {
            title: mode,
            querySelector: () => (missing ? null : makePanel(mode)),
          });
          resolve({ ok, url: destination, text: async () => key });
        },
      });
    });
  window.fetch = fetchAvailable ? fetch : undefined;
  vm.runInNewContext(source, {
    document,
    window,
    fetch,
    URL,
    AbortController,
    CustomEvent,
    DOMParser: class {
      parseFromString(key) {
        return pages.get(key);
      }
    },
  });
  function click(path, extra = {}) {
    const event = new Event("click", { cancelable: true });
    Object.defineProperty(event, "target", { value: link(path) });
    Object.assign(event, { button: 0, ...extra });
    document.dispatchEvent(event);
    return event;
  }
  function navigate(path) {
    window.location.href = new URL(path, origin).href;
    window.dispatchEvent(new Event("popstate"));
  }
  function busy(value) {
    document.dispatchEvent(
      new CustomEvent("campusloop:auth-busy", { detail: { busy: value } }),
    );
  }
  function lifecycle(type, persisted = false) {
    const event = new Event(type);
    event.persisted = persisted;
    window.dispatchEvent(event);
  }
  return {
    document,
    window,
    requests,
    pushes,
    replacements,
    story,
    click,
    navigate,
    busy,
    lifecycle,
    panel: () => current,
    replacementCount: () => replacementCount,
    focused: () => focused,
  };
}

test("只替换登录卡片，保留左侧场景并通知表单初始化", async () => {
  const e = environment();
  const story = e.document.querySelector(".auth-story");
  let mounts = 0;
  e.document.addEventListener("campusloop:auth-panel-changed", () => mounts++);
  assert.equal(
    e.click("/staff-login?returnTo=%2Ffavorites%3Fcategory%3Ddigital")
      .defaultPrevented,
    true,
  );
  assert.match(
    e.requests[0].url,
    /returnTo=%2Ffavorites%3Fcategory%3Ddigital$/,
  );
  e.requests[0].resolve("staff");
  await flush();
  assert.equal(e.panel().mode, "staff");
  assert.equal(e.document.querySelector(".auth-story"), story);
  assert.equal(e.replacementCount(), 1);
  assert.equal(mounts, 1);
  assert.equal(e.focused(), e.panel().title);
  assert.equal(e.document.title, "staff");
  assert.equal(e.pushes.length, 1);
});

test("快速切换只采纳最后一次响应，旧请求结束不会解除新请求状态", async () => {
  const e = environment();
  e.click("/staff-login");
  e.click("/register");
  assert.equal(e.requests[0].options.signal.aborted, true);
  e.requests[0].resolve("staff");
  await flush();
  assert.equal(e.panel().mode, "student");
  assert.equal(e.panel().getAttribute("aria-busy"), "true");
  e.requests[1].resolve("activation");
  await flush();
  assert.equal(e.panel().mode, "activation");
  assert.equal(e.panel().getAttribute("aria-busy"), undefined);
});

test("点回当前身份取消仍在加载的切换", async () => {
  const e = environment();
  e.click("/staff-login");
  e.click("/login");
  e.requests[0].resolve("staff");
  await flush();
  assert.equal(e.requests.length, 1);
  assert.equal(e.panel().mode, "student");
  assert.equal(e.pushes.length, 0);
});

test("登录提交取消在途切换，并阻止重复身份切换", async () => {
  const e = environment();
  e.click("/staff-login");
  e.busy(true);
  e.click("/register");
  assert.equal(e.requests.length, 1);
  assert.equal(e.requests[0].options.signal.aborted, true);
  assert.ok(
    e
      .panel()
      .links.every((item) => item.getAttribute("aria-disabled") === "true"),
  );
  e.requests[0].resolve("staff");
  await flush();
  assert.equal(e.panel().mode, "student");
  e.busy(false);
  e.click("/register");
  assert.equal(e.requests.length, 2);
});

test("前进后退局部恢复，提交期间的历史切换在恢复输入后执行", async () => {
  const e = environment();
  e.click("/staff-login");
  e.requests[0].resolve("staff");
  await flush();
  e.busy(true);
  e.navigate("/login");
  assert.equal(e.requests.length, 1);
  e.busy(false);
  assert.equal(e.requests.length, 2);
  e.requests[1].resolve("student");
  await flush();
  assert.equal(e.panel().mode, "student");
  assert.equal(e.pushes.length, 1);
  e.navigate("/staff-login");
  e.requests[2].resolve("staff");
  await flush();
  assert.equal(e.panel().mode, "staff");
  assert.equal(e.pushes.length, 1);
});

test("请求失败保留表单，历史导航失败时恢复与表单一致的地址", async () => {
  const e = environment();
  e.click("/staff-login");
  e.requests[0].reject(new Error("offline"));
  await flush();
  assert.equal(e.panel().mode, "student");
  assert.equal(e.panel().feedback.hidden, false);
  assert.match(e.panel().feedback.text.textContent, /请再试一次/);
  assert.equal(e.focused(), e.panel().feedback);
  e.navigate("/register");
  e.requests[1].resolve("bad", { ok: false });
  await flush();
  assert.equal(e.window.location.href, "http://localhost:8083/login");
  assert.equal(e.replacements.length, 1);
});

test("离开页面中止切换，历史缓存恢复后重新加载与地址对应的卡片", async () => {
  const e = environment();
  e.navigate("/staff-login");
  e.lifecycle("pagehide");
  assert.equal(e.requests[0].options.signal.aborted, true);
  assert.equal(e.panel().getAttribute("aria-busy"), undefined);
  e.requests[0].resolve("staff");
  await flush();
  e.lifecycle("pageshow", true);
  e.requests[1].resolve("staff");
  await flush();
  assert.equal(e.panel().mode, "staff");
});

test("仅增强应用自身入口，保留修饰键和缺少fetch时的原生链接", () => {
  const e = environment({ base: "/campus" });
  assert.equal(
    e.click("/campus/staff-login", { ctrlKey: true }).defaultPrevented,
    false,
  );
  assert.equal(
    e.click("https://example.invalid/login").defaultPrevented,
    false,
  );
  assert.equal(e.click("/market").defaultPrevented, false);
  assert.equal(e.requests.length, 0);
  assert.equal(e.click("/campus/staff-login").defaultPrevented, true);
  assert.equal(e.requests.length, 1);
  assert.equal(
    environment({ fetchAvailable: false }).click("/staff-login")
      .defaultPrevented,
    false,
  );
});

test("重定向到其他页面或缺失登录卡片的响应保留当前表单", async () => {
  const e = environment();
  e.click("/staff-login");
  e.requests[0].resolve("foreign", {
    destination: "https://example.invalid/login",
  });
  await flush();
  assert.equal(e.replacementCount(), 0);
  e.click("/staff-login");
  e.requests[1].resolve("missing", { missing: true });
  await flush();
  assert.equal(e.replacementCount(), 0);
});
