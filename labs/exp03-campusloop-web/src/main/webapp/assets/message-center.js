// 通知作为系统会话打开；保留聊天DOM，使会话位置与未发送内容随切换保留。
(() => {
  const root = document.querySelector("[data-message-center]");
  if (!root) return;
  const chat = root.querySelector("[data-chat-pane]");
  let chatUrl = new URL(location.href);
  let hadSelection = root.classList.contains("has-selected");
  let request = null,
    generation = 0;
  const toast = (message) => {
    const bar = document.querySelector("[data-snackbar]");
    bar.querySelector("span").textContent = message;
    bar.classList.add("show");
  };

  function select(mode) {
    root.dataset.activePane = mode;
    root.classList.toggle("is-notifications", mode === "notifications");
    root.classList.toggle(
      "has-selected",
      mode === "notifications" || (mode === "chat" && hadSelection),
    );
    if (chat) chat.hidden = mode !== "chat";
    const notifications = root.querySelector("[data-notification-pane]");
    if (notifications) notifications.hidden = mode !== "notifications";
    const entry = root.querySelector("[data-notification-contact]");
    if (entry) {
      entry.classList.toggle("active", mode === "notifications");
      if (mode === "notifications") entry.setAttribute("aria-current", "page");
      else entry.removeAttribute("aria-current");
    }
    document.title =
      mode === "notifications" ? "CampusLoop · 通知" : "CampusLoop · 消息";
    root.dispatchEvent(new CustomEvent("campusloop:message-pane"));
  }

  root.addEventListener("campusloop:active-conversation-deleted", (event) => {
    const placeholder = document.querySelector("[data-chat-placeholder]");
    chat.replaceChildren(placeholder.content.cloneNode(true));
    root.dataset.thread = "0";
    root.dataset.history = "false";
    hadSelection = false;
    chatUrl = new URL(`${root.dataset.base}/conversations`, location.origin);
    chatUrl.search = new URLSearchParams({ ...event.detail, view: "list" });
    if (root.dataset.activePane !== "notifications") {
      history.replaceState(null, "", chatUrl);
      select("list");
    }
  });

  async function notifications(url, options = {}, push = true) {
    request?.abort();
    const current = ++generation;
    request = new AbortController();
    root.setAttribute("aria-busy", "true");
    try {
      const response = await fetch(url, {
        ...options,
        credentials: "same-origin",
        headers: { Accept: "text/html" },
        signal: request.signal,
      });
      const page = new DOMParser().parseFromString(
        await response.text(),
        "text/html",
      );
      // 快速切换时仅接纳最新一轮响应，旧结果不能重新打开通知。
      if (current !== generation) return;
      const pane = page.querySelector("[data-notification-pane]");
      if (!response.ok || !pane) {
        location.assign(response.url);
        return;
      }
      // 只换通知区域与预览，聊天输入框留在原处。
      const previous = root.querySelector("[data-notification-pane]");
      const imported = document.importNode(pane, true);
      if (previous) previous.replaceWith(imported);
      else root.append(imported);
      const preview = page.querySelector("[data-notification-contact]");
      if (preview)
        root
          .querySelector("[data-notification-contact]")
          .replaceWith(document.importNode(preview, true));
      const nextBell = page.querySelector("[data-notification-entry]");
      const bell = document.querySelector("[data-notification-entry]");
      if (bell && nextBell) {
        bell.setAttribute("aria-label", nextBell.getAttribute("aria-label"));
        bell.querySelector(".notification-dot").hidden =
          nextBell.querySelector(".notification-dot").hidden;
      }
      select("notifications");
      if (push) history.pushState(null, "", response.url);
    } catch (error) {
      if (error.name !== "AbortError") toast("通知暂时未能打开，请再试一次。");
    } finally {
      if (current === generation) root.removeAttribute("aria-busy");
    }
  }

  document.addEventListener("click", (event) => {
    if (
      event.defaultPrevented ||
      event.button !== 0 ||
      event.metaKey ||
      event.ctrlKey ||
      event.shiftKey ||
      event.altKey
    )
      return;
    const link = event.target.closest("a[href]");
    if (!link || link.target || link.hasAttribute("download")) return;
    const destination = new URL(link.href);
    if (destination.origin !== location.origin) return;
    const noticePath = `${root.dataset.base}/messages`;
    if (
      link.classList.contains("conversation-back") &&
      destination.searchParams.get("view") === "list"
    ) {
      event.preventDefault();
      request?.abort();
      ++generation;
      root.removeAttribute("aria-busy");
      select("list");
      history.pushState(null, "", destination);
    } else if (destination.pathname === noticePath) {
      event.preventDefault();
      notifications(destination);
    } else if (
      chat &&
      (link.matches("[data-chat-entry]") ||
        destination.href === chatUrl.href ||
        (link.dataset.contactId === root.dataset.thread &&
          root.dataset.history !== "true"))
    ) {
      event.preventDefault();
      request?.abort();
      ++generation;
      root.removeAttribute("aria-busy");
      select("chat");
      history.pushState(null, "", chatUrl);
    }
  });

  document.addEventListener("submit", async (event) => {
    const form = event.target;
    if (!form.matches("[data-notification-local]")) return;
    event.preventDefault();
    const button = event.submitter || form.querySelector("button");
    const body = new URLSearchParams(new FormData(form));
    button.disabled = true;
    await notifications(form.getAttribute("action"), { method: "POST", body });
    button.disabled = false;
  });

  window.addEventListener("popstate", () => {
    if (location.pathname === `${root.dataset.base}/messages`)
      notifications(location.href, {}, false);
    else if (new URL(location.href).searchParams.get("view") === "list") {
      request?.abort();
      ++generation;
      root.removeAttribute("aria-busy");
      select("list");
    } else if (chat && location.href === chatUrl.href) {
      request?.abort();
      ++generation;
      root.removeAttribute("aria-busy");
      select("chat");
    } else location.reload();
  });
  window.addEventListener("pagehide", () => request?.abort());
})();
