(() => {
  const root = document.querySelector("[data-conversation-page]");
  if (!root) return;
  const listVisible = () =>
    root.dataset.activePane !== "notifications" &&
    !root.classList.contains("is-selecting");
  const chatVisible = () =>
    root.dataset.activePane === "chat" && listVisible();
  const base = root.dataset.base;
  let id = Number(root.dataset.thread),
    history = root.dataset.history === "true",
    timeline = root.querySelector("[data-chat-timeline]"),
    form = root.querySelector("[data-chat-send]"),
    readForm = root.querySelector("[data-chat-read]"),
    jump = root.querySelector("[data-chat-jump]"),
    cleared = root.querySelector("[data-chat-cleared]"),
    deletedThrough = Number(root.dataset.deletedThrough);
  const sync = root.querySelector("[data-chat-sync]");
  let after = Number(root.dataset.after),
    marked = 0;
  let busy = false,
    reading = false,
    stopped = false,
    sending = false;
  let writable = Boolean(form);
  let forced = false,
    failures = 0,
    timer,
    selectionRevision = 0;
  const nearBottom = () =>
    !timeline ||
    timeline.scrollHeight - timeline.scrollTop - timeline.clientHeight < 55;
  const latestVisible = () => {
    if (!timeline?.lastElementChild) return false;
    const last = timeline.lastElementChild.getBoundingClientRect();
    const area = timeline.getBoundingClientRect();
    return (
      last.bottom <= Math.min(window.innerHeight, area.bottom) + 2 &&
      last.bottom > Math.max(0, area.top)
    );
  };
  const scrollEnd = () => {
    if (timeline) timeline.scrollTop = timeline.scrollHeight;
  };
  const url = (path, params) => `${base}${path}?${new URLSearchParams(params)}`;
  const updateList = (detail) =>
    root.dispatchEvent(new CustomEvent("campusloop:conversation-list", { detail }));
  const node = (tag, className, text) => {
    const el = document.createElement(tag);
    if (className) el.className = className;
    if (text !== undefined) el.textContent = text;
    return el;
  };
  function olderLink() {
    const older = root.querySelector("[data-chat-older]");
    const first = Number(timeline.firstElementChild?.dataset.sequence);
    older.hidden = !(first > deletedThrough + 1);
    if (!older.hidden) older.href = url("/conversations", { id, before: first });
  }
  function append(message) {
    if (timeline.querySelector(`[data-sequence="${message.sequence}"]`)) return;
    const item = node(
      "article",
      `chat-message ${message.own ? "own" : "peer"}`,
    );
    item.dataset.sequence = message.sequence;
    const meta = node("div", "chat-message-meta");
    meta.append(node("time", "", message.time));
    if (message.own)
      meta.append(
        node("span", "chat-read-state", message.read ? "已读" : "已发送"),
      );
    item.append(node("div", "chat-bubble", message.body), meta);
    timeline.append(item);
    // 当前窗口保留最近120条；更早内容由服务器游标分页提供。
    while (timeline.children.length > 120) timeline.firstElementChild.remove();
    olderLink();
    cleared.hidden = true;
  }
  async function jsonFetch(target, options = {}) {
    const response = await fetch(target, {
      ...options,
      headers: { Accept: "application/json", ...options.headers },
    });
    if (
      response.redirected ||
      !response.headers.get("content-type")?.includes("application/json")
    ) {
      const error = new Error(
        response.status === 503
          ? "当前处理较多，请稍后用原凭据重试。"
          : "会话状态已变化，请刷新页面后继续。",
      );
      error.status = response.status;
      if (response.status < 500) stopped = true;
      throw error;
    }
    const data = await response.json();
    if (!response.ok) {
      const error = new Error(data.error || "发送暂时失败，请重试。");
      error.status = response.status;
      throw error;
    }
    return data;
  }
  async function markRead() {
    if (
      !id ||
      history ||
      !readForm ||
      reading ||
      !chatVisible() ||
      document.hidden ||
      !nearBottom() ||
      !latestVisible() ||
      after <= marked ||
      stopped
    )
      return;
    reading = true;
    const through = after;
    const revision = selectionRevision;
    try {
      const payload = new URLSearchParams(new FormData(readForm));
      payload.set("through", through);
      const data = await jsonFetch(`${base}/conversations`, {
        method: "POST",
        body: payload,
      });
      if (revision === selectionRevision && chatVisible()) {
        marked = Math.max(marked, Number(data.through));
        updateList(data);
      }
    } catch {
      // 保留已读上界，下次可见更新再提交。
    } finally {
      reading = false;
    }
  }
  function schedule(delay = 3000) {
    clearTimeout(timer);
    if (!stopped && !document.hidden && listVisible()) timer = setTimeout(poll, delay);
  }
  // 每批按连续序号增量拉取；历史分页视图暂停自动推进，保留当前阅读位置。
  async function poll(force = false) {
    if (force) forced = true;
    if (busy || document.hidden || stopped || !listVisible()) return;
    busy = true;
    const revision = selectionRevision;
    try {
      for (let batch = 0; batch < 2; batch++) {
        const activeId = chatVisible() && !history ? id : 0;
        const data = await jsonFetch(
          url("/conversations/updates", {
            id: activeId,
            after: activeId ? after : 0,
            q: root.dataset.query,
            page: root.dataset.page,
            unread: root.dataset.unread,
          }),
        );
        if (revision !== selectionRevision || !listVisible() ||
            (activeId && (!chatVisible() || activeId !== id))) return;
        updateList(data);
        if (activeId && timeline) {
          // 其他标签页删除会话时，移除已清理的缓存正文；后到的消息仍可增量显示。
          if (data.deletedThrough > deletedThrough) {
            deletedThrough = data.deletedThrough;
            after = Math.max(after, deletedThrough);
            for (const item of [...timeline.children]) {
              if (Number(item.dataset.sequence) <= deletedThrough) item.remove();
            }
            olderLink();
            cleared.hidden = timeline.childElementCount > 0;
          }
          const follow = forced || nearBottom();
          timeline.querySelectorAll(".chat-message.own").forEach((item) => {
            if (Number(item.dataset.sequence) <= data.counterpartRead)
              item.querySelector(".chat-read-state").textContent = "已读";
          });
          if (data.messages.length && !follow) {
            jump.hidden = false;
            break;
          }
          data.messages.forEach((message) => {
            append(message);
            after = message.sequence;
          });
          if (follow) {
            scrollEnd();
            jump.hidden = true;
          }
          if (form) {
            writable = Boolean(data.canSend);
            form.querySelector("[data-chat-submit]").disabled =
              !data.canSend || sending;
            if (!data.canSend) {
              form.querySelector("[data-chat-error]").textContent =
                data.sendReason;
              form.querySelector("[data-chat-error]").hidden = false;
            }
          }
        }
        if (!data.more) break;
      }
      forced = false;
      failures = 0;
      sync.hidden = true;
      await markRead();
    } catch (failure) {
      if (revision !== selectionRevision) return;
      failures++;
      if (failures >= 2 || stopped) {
        sync.textContent = stopped ? "请刷新页面后继续。" : "暂时无法连接，正在重试。";
        sync.hidden = false;
      }
      if (stopped && form) {
        form.querySelector("[data-chat-submit]").disabled = true;
        form.querySelector("[data-chat-error]").textContent = failure.message;
        form.querySelector("[data-chat-error]").hidden = false;
      }
    } finally {
      busy = false;
      schedule(Math.min(30000, 3000 * 2 ** Math.min(failures, 3)));
    }
  }
  if (form) {
    const textarea = form.elements.body,
      button = form.querySelector("[data-chat-submit]"),
      error = form.querySelector("[data-chat-error]");
    form.addEventListener("submit", async (event) => {
      event.preventDefault();
    if (sending || stopped || !writable || !textarea.value.trim() || !chatVisible()) return;
      sending = true;
      button.disabled = true;
      error.hidden = true;
      textarea.readOnly = true;
      const original = textarea.value;
      try {
        const result = await jsonFetch(form.getAttribute("action"), {
          method: "POST",
          body: new URLSearchParams(new FormData(form)),
        });
        form.elements.requestKey.value = result.nextKey;
        textarea.value = "";
        textarea.readOnly = false;
        button.firstChild.textContent = "发送";
        await poll(true);
      } catch (failure) {
        textarea.value = original;
        const uncertain = !failure.status || failure.status >= 500;
        textarea.readOnly = uncertain;
        error.textContent =
          failure.message +
          (uncertain ? " 留言已保留，再次点击可核验并重试同一条留言。" : "");
        error.hidden = false;
        if (uncertain) button.firstChild.textContent = "重试发送";
      } finally {
        sending = false;
        button.disabled = stopped || !writable;
        if (!textarea.readOnly && chatVisible()) textarea.focus();
      }
    });
    textarea.addEventListener("keydown", (event) => {
      if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        form.requestSubmit();
      }
    });
  }
  if (readForm && !history) readForm.hidden = true;
  jump?.addEventListener("click", () => {
    scrollEnd();
    poll(true);
  });
  timeline?.addEventListener(
    "scroll",
    () => {
      if (nearBottom()) {
        markRead();
        if (jump && !jump.hidden) poll(true);
      }
    },
    { passive: true },
  );
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) clearTimeout(timer);
    else poll();
  });
  // 通知复用右侧区域；多选时固定当前列表，确认后再恢复后台刷新。
  root.addEventListener("campusloop:message-pane", () => {
    if (listVisible()) poll();
    else clearTimeout(timer);
  });
  root.addEventListener("campusloop:conversation-selection", () => {
    selectionRevision++;
    if (listVisible()) schedule();
    else clearTimeout(timer);
  });
  root.addEventListener("campusloop:active-conversation-deleted", () => {
    id = after = marked = deletedThrough = 0;
    history = false;
    timeline = form = readForm = jump = cleared = null;
  });
  window.addEventListener("pagehide", () => {
    stopped = true;
    clearTimeout(timer);
  });
  // 从公开资料返回时，浏览器可能恢复缓存页面；重新启动检查并核对当前权限。
  window.addEventListener("pageshow", (event) => {
    if (!event.persisted) return;
    stopped = false;
    failures = 0;
    if (listVisible()) poll(true);
  });
  if (!history) {
    scrollEnd();
    markRead();
  }
  schedule(800);
})();
