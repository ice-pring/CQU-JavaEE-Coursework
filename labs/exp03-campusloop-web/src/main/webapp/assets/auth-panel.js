"use strict";

// 身份与激活入口沿用服务端JSP，只替换右侧卡片，左侧画布和轨道持续运行。
(() => {
  let panel = document.querySelector("[data-auth-panel]");
  if (!panel || !window.fetch) return;
  const base = panel.dataset.authBase;
  const routes = new Set(
    ["/login", "/staff-login", "/register"].map((path) => base + path),
  );
  let renderedUrl = window.location.href;
  let controller = null;
  let generation = 0;
  let submitting = false;
  let deferredHistory = null;

  function allowed(url) {
    return url.origin === window.location.origin && routes.has(url.pathname);
  }

  function cancelLoad() {
    generation++;
    controller?.abort();
    controller = null;
    panel.removeAttribute("aria-busy");
  }

  function showError() {
    const feedback = panel.querySelector("[data-auth-feedback]");
    feedback.querySelector("[data-auth-feedback-text]").textContent =
      "暂时未能切换，请再试一次。";
    feedback.hidden = false;
    feedback.focus({ preventScroll: true });
  }

  // 切换只替换右侧卡片，并同步地址历史；请求序号和取消信号共同阻止迟到响应。
  async function load(url, push) {
    cancelLoad();
    const requestId = generation;
    if (url.href === renderedUrl) return;
    const request = new AbortController();
    controller = request;
    panel.setAttribute("aria-busy", "true");
    try {
      const response = await fetch(url.href, {
        credentials: "same-origin",
        headers: { Accept: "text/html" },
        signal: request.signal,
      });
      const page = new DOMParser().parseFromString(
        await response.text(),
        "text/html",
      );
      const destination = new URL(response.url);
      const next = page.querySelector("[data-auth-panel]");
      if (requestId !== generation || request.signal.aborted) return;
      if (!response.ok || !allowed(destination) || !next)
        throw new Error("登录区域切换失败");
      const replacement = document.importNode(next, true);
      panel.replaceWith(replacement);
      panel = replacement;
      document.title = page.title;
      if (push && destination.href !== window.location.href)
        window.history.pushState(null, "", destination.href);
      renderedUrl = destination.href;
      document.dispatchEvent(new CustomEvent("campusloop:auth-panel-changed"));
      panel.querySelector("#auth-panel-title").focus();
    } catch (error) {
      if (requestId !== generation || request.signal.aborted) return;
      // 历史导航失败时让地址与仍在显示的表单保持一致，保留重试入口。
      if (!push) window.history.replaceState(null, "", renderedUrl);
      showError();
    } finally {
      if (requestId === generation) {
        controller = null;
        panel.removeAttribute("aria-busy");
      }
    }
  }

  document.addEventListener("click", (event) => {
    const link = event.target.closest("[data-auth-panel-link]");
    if (
      !link ||
      event.button !== 0 ||
      event.ctrlKey ||
      event.metaKey ||
      event.shiftKey ||
      event.altKey
    )
      return;
    const url = new URL(link.href);
    if (!allowed(url)) return;
    event.preventDefault();
    if (submitting) return;
    load(url, true);
  });

  document.addEventListener("campusloop:auth-busy", (event) => {
    submitting = event.detail.busy;
    // 提交已开始时保留当前表单，避免先前的身份切换响应替换正在验证的账号。
    if (submitting) cancelLoad();
    panel.querySelectorAll("[data-auth-panel-link]").forEach((link) => {
      if (submitting) link.setAttribute("aria-disabled", "true");
      else link.removeAttribute("aria-disabled");
    });
    if (!submitting && deferredHistory) {
      const url = deferredHistory;
      deferredHistory = null;
      load(url, false);
    }
  });
  window.addEventListener("popstate", () => {
    const url = new URL(window.location.href);
    if (!allowed(url)) return;
    // 登录提交期间保留当前表单，待失败重试或历史恢复后再处理区域切换。
    if (submitting) deferredHistory = url;
    else load(url, false);
  });
  window.addEventListener("pagehide", cancelLoad);
  window.addEventListener("pageshow", (event) => {
    const url = new URL(window.location.href);
    if (event.persisted && !controller && !submitting && allowed(url))
      load(url, false);
  });
})();
