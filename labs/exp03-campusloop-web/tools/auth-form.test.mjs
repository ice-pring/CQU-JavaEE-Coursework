import { readFileSync } from "node:fs";
import vm from "node:vm";
import test from "node:test";
import assert from "node:assert/strict";

const source = readFileSync(
  new URL("../src/main/webapp/assets/auth-form.js", import.meta.url),
  "utf8",
);
const flush = () => new Promise((resolve) => setImmediate(resolve));

// 最小DOM替身只记录用户可见状态；网络使用可控制的Promise，覆盖竞态与中断。
function environment({ activation = false, fetchAvailable = true } = {}) {
  let focused = null;
  class Element {
    constructor(name = "") {
      this.name = name;
      this.hidden = false;
      this.disabled = false;
      this.textContent = "";
      this.value = "";
      this.attributes = new Map();
      this.events = new Map();
      this.children = new Map();
      this.classes = new Set();
      this.classList = {
        add: (...names) => names.forEach((n) => this.classes.add(n)),
        remove: (...names) => names.forEach((n) => this.classes.delete(n)),
        replace: (before, after) => {
          this.classes.delete(before);
          this.classes.add(after);
        },
      };
    }
    setAttribute(k, v) {
      this.attributes.set(k, v);
    }
    getAttribute(k) {
      return this.attributes.get(k);
    }
    removeAttribute(k) {
      this.attributes.delete(k);
    }
    addEventListener(event, callback) {
      this.events.set(event, [...(this.events.get(event) || []), callback]);
    }
    removeEventListener(event, callback) {
      this.events.set(
        event,
        (this.events.get(event) || []).filter((item) => item !== callback),
      );
    }
    dispatchEvent(event) {
      this.emit(event.type, event);
      return true;
    }
    emit(event, details = {}) {
      for (const callback of this.events.get(event) || []) callback(details);
    }
    querySelector(selector) {
      return this.children.get(selector);
    }
    focus() {
      focused = this;
    }
    setSelectionRange(start, end) {
      this.selectionStart = start;
      this.selectionEnd = end;
    }
  }
  const inputs = Object.fromEntries(
    [
      "username",
      "password",
      "portal",
      "action",
      "csrf",
      "returnTo",
      ...(activation ? ["name", "credential"] : []),
    ].map((name) => [name, new Element(name)]),
  );
  Object.assign(inputs.password, {
    type: "password",
    value: "Demo123!",
    selectionStart: 2,
    selectionEnd: 4,
  });
  inputs.username.value = "20240001";
  inputs.portal.value = "student";
  inputs.action.value = activation ? "register" : "login";
  inputs.csrf.value = "csrf-before";
  inputs.returnTo.value = "/market";
  const fields = [
    inputs.username,
    inputs.password,
    ...(activation ? [inputs.name, inputs.credential] : []),
  ];
  function form(elements, main = false) {
    const node = new Element(),
      button = new Element();
    node.action = elements.action; // 浏览器命名属性会遮蔽action，测试必须保留这一风险。
    node.setAttribute("action", "/auth");
    node.elements = { namedItem: (name) => elements[name] };
    node.values = elements;
    node.querySelectorAll = () => (main ? fields : []);
    node.children.set('button[type="submit"]', button);
    button.children.set(
      "[data-auth-submit-label]",
      Object.assign(new Element(), { textContent: "登录" }),
    );
    button.children.set(
      ".auth-submit-spinner",
      Object.assign(new Element(), { hidden: true }),
    );
    return node;
  }
  const main = form(inputs, true);
  const demoInputs = Object.fromEntries(
    ["action", "username", "csrf"].map((name) => [name, new Element(name)]),
  );
  demoInputs.action.value = "demo";
  demoInputs.username.value = "suqing";
  demoInputs.csrf.value = "csrf-before";
  const demo = form(demoInputs);
  const toggle = new Element();
  toggle.children.set("[data-password-show]", new Element());
  toggle.children.set("[data-password-hide]", new Element());
  const feedback = new Element(),
    feedbackText = new Element(),
    caps = new Element(),
    status = new Element();
  feedback.hidden = true;
  feedback.dataset = {};
  feedback.children.set("[data-auth-feedback-text]", feedbackText);
  const body = new Element(),
    window = new Element(),
    document = new Element(),
    timers = new Map();
  const requests = [],
    destinations = [];
  const fetch = (url, options) =>
    new Promise((resolve, reject) => {
      requests.push({
        url,
        options,
        resolve: (ok, data) => resolve({ ok, json: async () => data }),
        reject,
      });
      options.signal.addEventListener("abort", () =>
        reject(new Error("aborted")),
      );
    });
  Object.assign(window, {
    fetch: fetchAvailable ? fetch : undefined,
    location: {
      origin: "http://localhost:8083",
      href: "http://localhost:8083/login",
      assign: (url) => destinations.push(url),
    },
    matchMedia: () => ({ matches: false }),
  });
  const notes = Object.fromEntries(
    fields.map((input) => [`auth-${input.name}-error`, new Element()]),
  );
  const selectors = {
    "[data-auth-main]": main,
    "[data-password-toggle]": toggle,
    ".auth-caps-lock": caps,
    "[data-auth-feedback]": feedback,
    "[data-auth-status]": status,
  };
  let timerId = 0;
  Object.assign(document, {
    querySelectorAll: () => [main, demo],
    querySelector: (s) => selectors[s],
    getElementById: (id) => notes[id],
    body,
  });
  vm.runInNewContext(source, {
    document,
    CustomEvent: class {
      constructor(type, options = {}) {
        this.type = type;
        this.detail = options.detail;
      }
    },
    window,
    fetch,
    URL,
    URLSearchParams,
    AbortController,
    queueMicrotask,
    FormData: class {
      constructor(node) {
        this.pairs = Object.entries(node.values).map(([name, input]) => [
          name,
          input.value,
        ]);
      }
      [Symbol.iterator]() {
        return this.pairs[Symbol.iterator]();
      }
    },
    setTimeout: (callback, delay) => {
      const id = ++timerId;
      timers.set(id, { callback, delay });
      return id;
    },
    clearTimeout: (id) => timers.delete(id),
  });
  const button = (node) => node.querySelector('button[type="submit"]');
  const submit = (node = main) => {
    const event = {
      submitter: button(node),
      defaultPrevented: false,
      preventDefault() {
        this.defaultPrevented = true;
      },
    };
    node.emit("submit", event);
    return event;
  };
  const runTimer = (delay) => {
    const [id, timer] = [...timers].find(([, timer]) => timer.delay === delay);
    timers.delete(id);
    timer.callback();
  };
  return {
    inputs,
    fields,
    main,
    demo,
    demoInputs,
    toggle,
    caps,
    feedback,
    feedbackText,
    requests,
    destinations,
    window,
    document,
    button,
    submit,
    runTimer,
    notes,
    focused: () => focused,
  };
}

test("密码显隐保留选区，历史恢复重新遮蔽", () => {
  const e = environment();
  e.toggle.emit("click");
  assert.equal(e.inputs.password.type, "text");
  assert.equal(e.toggle.getAttribute("aria-pressed"), "true");
  assert.deepEqual(
    [e.inputs.password.selectionStart, e.inputs.password.selectionEnd],
    [2, 4],
  );
  e.window.emit("pageshow");
  assert.equal(e.inputs.password.type, "password");
});

test("CapsLock提示随键盘状态与失焦更新", () => {
  const e = environment();
  e.inputs.password.emit("keyup", { getModifierState: () => true });
  assert.equal(e.caps.hidden, false);
  e.inputs.password.emit("keydown", { getModifierState: () => false });
  assert.equal(e.caps.hidden, true);
  e.inputs.password.emit("keyup", { getModifierState: () => true });
  e.inputs.password.emit("blur");
  assert.equal(e.caps.hidden, true);
});

test("多个必填项同时无效时焦点停在第一项", () => {
  const e = environment();
  for (const input of e.fields) {
    input.validity = { valueMissing: true };
    e.main.emit("invalid", { target: input, preventDefault() {} });
  }
  e.runTimer(0);
  assert.equal(e.focused(), e.inputs.username);
  assert.equal(e.notes["auth-password-error"].textContent, "请填写密码。");
});

test("一次提交锁定全部入口，action字段遮蔽与重复点击均可处理", () => {
  const e = environment();
  const busy = [];
  e.document.addEventListener("campusloop:auth-busy", (event) =>
    busy.push(event.detail.busy),
  );
  assert.equal(e.submit().defaultPrevented, true);
  e.submit(e.demo);
  assert.equal(e.requests.length, 1);
  assert.equal(e.requests[0].url, "/auth");
  assert.equal(e.requests[0].options.body.get("password"), "Demo123!");
  assert.ok(
    e.button(e.main).disabled &&
      e.button(e.demo).disabled &&
      e.inputs.username.readOnly,
  );
  assert.deepEqual(busy, [true]);
  e.window.emit("pageshow");
  assert.deepEqual(busy, [true, false]);
});

test("错误后保留输入并定位密码，更新所有表单的CSRF后可重试", async () => {
  const e = environment();
  e.submit();
  e.requests[0].resolve(false, {
    message: "凭据错误",
    field: "password",
    csrf: "csrf-after",
  });
  await flush();
  assert.equal(e.inputs.username.value, "20240001");
  assert.equal(e.focused(), e.inputs.password);
  assert.equal(e.inputs.password.getAttribute("aria-invalid"), "true");
  assert.equal(e.feedback.hidden, true);
  assert.equal(e.notes["auth-password-error"].textContent, "凭据错误");
  assert.equal(e.demoInputs.csrf.value, "csrf-after");
  assert.equal(e.button(e.demo).disabled, false);
  e.submit();
  assert.equal(e.requests[1].options.body.get("csrf"), "csrf-after");
});

test("服务器确认成功后显示确认并进入本地目标", async () => {
  const e = environment();
  e.submit(e.demo);
  e.requests[0].resolve(true, { redirect: "/market", message: "欢迎回来" });
  await flush();
  assert.equal(
    e.button(e.demo).querySelector("[data-auth-submit-label]").textContent,
    "登录成功",
  );
  assert.equal(e.destinations.length, 0);
  e.runTimer(200);
  assert.deepEqual(e.destinations, ["http://localhost:8083/market"]);
});

test("外部返回地址进入可重试错误状态", async () => {
  const e = environment();
  e.submit();
  e.requests[0].resolve(true, { redirect: "https://example.invalid/" });
  await flush();
  assert.equal(e.feedback.hidden, false);
  assert.equal(e.button(e.main).disabled, false);
  assert.equal(e.destinations.length, 0);
});

test("超时释放输入且激活结果提示先核验，保持一次请求", async () => {
  const e = environment({ activation: true });
  e.submit();
  e.runTimer(15000);
  await flush();
  assert.equal(e.inputs.username.readOnly, false);
  assert.equal(e.requests.length, 1);
  assert.match(e.feedbackText.textContent, /先尝试学号登录/);
});

test("历史恢复后旧请求结果不能覆盖新的页面状态", async () => {
  const e = environment();
  e.submit();
  e.window.emit("pagehide");
  e.window.emit("pageshow");
  await flush();
  assert.equal(e.feedback.hidden, true);
  assert.equal(e.button(e.main).disabled, false);
  e.submit();
  e.requests[1].resolve(false, { message: "请核对密码", field: "password" });
  await flush();
  assert.equal(e.feedbackText.textContent, "请核对密码");
});

test("缺少fetch时保留原生表单提交", () => {
  const e = environment({ fetchAvailable: false });
  assert.equal(e.submit().defaultPrevented, false);
  assert.equal(e.requests.length, 0);
});
