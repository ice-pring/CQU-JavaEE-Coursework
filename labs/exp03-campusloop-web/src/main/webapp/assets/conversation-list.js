(() => {
  const root = document.querySelector("[data-message-center]");
  const toggle = root?.querySelector("[data-select-conversations]");
  if (!toggle) return;
  const list = root.querySelector("[data-chat-contacts]");
  const total = root.querySelector("[data-contact-total]");
  const pagination = root.querySelector("[data-contact-pagination]");
  const bulk = root.querySelector("[data-conversation-bulk]");
  const review = bulk.querySelector("[data-review-conversation-delete]");
  const count = bulk.querySelector("[data-conversation-selection-count]");
  const dialog = root.querySelector("[data-conversation-delete-dialog]");
  const title = dialog.querySelector("[data-conversation-delete-title]");
  const form = dialog.querySelector("[data-conversation-delete-form]");
  const confirm = form.querySelector("[type=submit]");
  const cancel = form.querySelector("[data-close-dialog]");
  const error = form.querySelector("[data-conversation-delete-error]");
  const search = root.querySelector(".conversation-search");
  const base = root.dataset.base;
  let selecting = false;
  let deleting = false;
  let snapshot;
  toggle.hidden = false;

  const node = (tag, className, text) => {
    const el = document.createElement(tag);
    if (className) el.className = className;
    if (text !== undefined) el.textContent = text;
    return el;
  };
  const checks = () => [...list.querySelectorAll(".conversation-check")];
  const selection = () => checks().filter((check) => check.checked);
  const filters = () => ({
    q: search.elements.q.defaultValue,
    unread: search.elements.unread.value,
    page: root.dataset.page || "1",
  });
  const url = (path, params) => `${base}${path}?${new URLSearchParams(params)}`;

  // 聊天与系统通知各自统计；删除会话后与后台拉取共用同一套角标更新。
  function totals(data) {
    document.querySelectorAll("[data-chat-unread]").forEach((el) => {
      const badge = el.hasAttribute("data-chat-badge");
      el.textContent = badge && data.unread > 99 ? "99+" : data.unread;
      if (badge) el.hidden = !(data.unread > 0);
    });
    document.querySelectorAll("[data-chat-entry]").forEach((entry) => {
      entry.setAttribute(
        "aria-label",
        data.unread > 0 ? `消息，${data.unread}条未读聊天` : "消息",
      );
    });
    const notifications = data.globalUnread - data.unread;
    document.querySelectorAll("[data-notification-count]").forEach((badge) => {
      badge.textContent = notifications > 99 ? "99+" : notifications;
      badge.hidden = !(notifications > 0);
    });
    const bell = document.querySelector("[data-notification-entry]");
    if (bell) {
      bell.setAttribute(
        "aria-label",
        notifications > 0 ? `通知，${notifications}条未读` : "通知",
      );
      bell.querySelector(".notification-dot").hidden = !(notifications > 0);
    }
  }

  function render(data) {
    totals(data);
    if (!data.contacts || selecting) return;
    const next = JSON.stringify([data.page, data.pages, data.total, data.contacts, root.dataset.thread]);
    if (next === snapshot) return;
    snapshot = next;
    root.dataset.page = data.page;
    const query = filters();
    const fragment = document.createDocumentFragment();
    for (const contact of data.contacts) {
      const row = node("div", "conversation-contact");
      row.dataset.contactRow = contact.id;
      row.classList.toggle("active", String(contact.id) === root.dataset.thread);
      const check = node("input", "conversation-check");
      check.type = "checkbox";
      check.value = `${contact.id}:${contact.lastSequence}`;
      check.setAttribute("aria-label", `选择与${contact.peerName}关于${contact.title}的会话`);
      check.hidden = true;
      const avatar = node("a", `avatar ${contact.peerColor}`, contact.peerInitial);
      avatar.href = url("/seller", { id: contact.peerId });
      avatar.setAttribute("aria-label", `查看${contact.peerName}的个人资料`);
      const copy = node("a", "contact-copy");
      copy.dataset.contactId = contact.id;
      copy.href = url("/conversations", { ...query, id: contact.id });
      const name = node("div", "contact-name");
      name.append(node("strong", "", contact.peerName), node("time", "", contact.time));
      const preview = node("div", "contact-preview");
      preview.append(node("span", "", contact.preview));
      if (contact.unread)
        preview.append(node("b", "chat-count", contact.unread > 99 ? "99+" : contact.unread));
      copy.append(name, node("span", "contact-product", contact.title), preview);
      row.append(check, avatar, copy);
      fragment.append(row);
    }
    if (!data.contacts.length) {
      const empty = node("div", "conversation-no-contacts");
      const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
      icon.setAttribute("class", "icon");
      icon.setAttribute("viewBox", "0 0 24 24");
      icon.setAttribute("aria-hidden", "true");
      const use = document.createElementNS(icon.namespaceURI, "use");
      use.setAttribute("href", `${base}/assets/icons/symbols.svg?v=4#forum`);
      icon.append(use);
      empty.append(
        icon,
        node("p", "", query.unread === "true" ? "未读咨询已看完" : query.q ? "没有找到相关咨询" : "还没有商品咨询"),
        node("span", "", "从商品详情开始聊聊吧。"),
      );
      fragment.append(empty);
    }
    list.replaceChildren(fragment);
    total.textContent = `${data.total}个会话`;
    toggle.disabled = !data.contacts.length;
    pagination.replaceChildren();
    const pageLink = (label, page) => {
      const link = node("a", "", label);
      link.href = url("/conversations", { ...query, page, view: "list" });
      return link;
    };
    if (data.page > 1) pagination.append(pageLink("上一页", data.page - 1));
    pagination.append(node("span", "", `${data.page} / ${data.pages}`));
    if (data.page < data.pages) pagination.append(pageLink("下一页", data.page + 1));
  }

  function refreshSelection() {
    const size = selection().length;
    review.disabled = !size;
    count.textContent = `已选${size}项`;
  }

  function selectMode(enabled) {
    selecting = enabled;
    root.classList.toggle("is-selecting", enabled);
    toggle.textContent = enabled ? "取消" : "多选";
    bulk.hidden = !enabled;
    for (const check of checks()) {
      check.hidden = !enabled;
      check.checked = false;
      const row = check.closest("[data-contact-row]");
      row.classList.remove("is-checked");
      for (const link of row.querySelectorAll("a")) {
        if (enabled) link.tabIndex = -1;
        else link.removeAttribute("tabindex");
      }
    }
    refreshSelection();
    root.dispatchEvent(new CustomEvent("campusloop:conversation-selection"));
  }

  root.addEventListener("campusloop:conversation-list", (event) => render(event.detail));
  toggle.disabled = !checks().length;
  toggle.addEventListener("click", () => selectMode(!selecting));
  list.addEventListener("change", (event) => {
    const check = event.target;
    if (!check.matches(".conversation-check")) return;
    check.closest("[data-contact-row]").classList.toggle("is-checked", check.checked);
    refreshSelection();
  });
  list.addEventListener("click", (event) => {
    const row = event.target.closest("[data-contact-row]");
    if (!selecting || !row || event.target.matches(".conversation-check")) return;
    event.preventDefault();
    row.querySelector(".conversation-check").click();
  });
  review.addEventListener("click", () => {
    const size = selection().length;
    if (!size) return;
    title.textContent = `删除这${size}个会话？`;
    error.hidden = true;
    dialog.showModal();
  });
  dialog.addEventListener("cancel", (event) => {
    if (deleting) event.preventDefault();
  });

  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    // 复选框带会话编号和当时的末条序号，让服务端保留勾选之后到达的消息。
    const selected = selection().map((check) => check.value);
    if (!selected.length || deleting) return;
    deleting = true;
    dialog.setAttribute("aria-busy", "true");
    cancel.disabled = confirm.disabled = true;
    error.hidden = true;
    const payload = new URLSearchParams(new FormData(form));
    for (const [name, value] of Object.entries(filters())) payload.set(name, value);
    for (const item of selected) payload.append("selection", item);
    try {
      const response = await fetch(form.getAttribute("action"), {
        method: "POST",
        headers: { Accept: "application/json" },
        body: payload,
      });
      if (!response.headers.get("content-type")?.includes("application/json"))
        throw new Error("请刷新页面后重试。");
      const data = await response.json();
      if (!response.ok) throw new Error(data.error || data.message || "删除未完成，请重试。");
      // 删到当前会话时同步清空右侧内容，保持与左侧列表一致。
      if (selected.some((item) => item.split(":")[0] === root.dataset.thread))
        root.dispatchEvent(new CustomEvent("campusloop:active-conversation-deleted", { detail: filters() }));
      dialog.close();
      selectMode(false);
      render(data);
      root.querySelector("[data-chat-sync]").hidden = true;
      const bar = document.querySelector("[data-snackbar]");
      bar.querySelector("span").textContent = `已删除${selected.length}个会话`;
      bar.classList.add("show");
      (toggle.disabled ? root.querySelector("#conversation-sidebar-title") : toggle).focus();
    } catch (failure) {
      error.textContent = failure instanceof TypeError ? "连接暂时中断，请重试。" : failure.message;
      error.hidden = false;
    } finally {
      deleting = false;
      dialog.removeAttribute("aria-busy");
      cancel.disabled = confirm.disabled = false;
    }
  });
})();
