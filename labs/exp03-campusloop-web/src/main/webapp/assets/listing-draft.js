"use strict";

// 草稿只保存可编辑文字，账号、空间及商品版本共同隔离；提交凭据和照片留在当前表单。
(() => {
  const context = document.querySelector("[data-listing-draft-context]");
  if (!context) return;
  const prefix = `campusloop:listing-draft:${context.dataset.draftBase}:${context.dataset.draftOwner}:${context.dataset.draftSpace}:`;
  let storage;
  try {
    storage = window.localStorage;
  } catch {}
  function read(key) {
    try {
      return JSON.parse(storage?.getItem(key) || "null");
    } catch {
      return null;
    }
  }
  const completed = context.dataset.completedToken;
  if (completed) {
    const key = `${prefix}${context.dataset.completedItem}:${context.dataset.completedVersion}`;
    // 仅清理服务端确认的那一次提交，保留其他标签页随后保存的文字。
    try {
      if (read(key)?.token === completed) storage.removeItem(key);
    } catch {}
  }
  const form = document.querySelector("[data-listing-form]");
  if (!form) return;
  const key = `${prefix}${form.dataset.draftItem}:${form.dataset.draftVersion}`;
  const names = [
    "title",
    "model",
    "category",
    "price",
    "condition",
    "description",
    "defects",
    "deliveryModes",
    "campus",
    "pickup",
  ];
  const fields = names.map((name) => form.elements.namedItem(name));
  const values = () =>
    Object.fromEntries(fields.map((field) => [field.name, field.value]));
  const initial = JSON.stringify(values());
  // 照片只参与未保存判断，恢复草稿时由用户重新选择本地文件。
  const photos = () =>
    JSON.stringify({
      order: form.elements.namedItem("photoOrder").value,
      files: [...form.elements.namedItem("photo").files].map((file) => [
        file.name,
        file.size,
        file.lastModified,
      ]),
    });
  const initialPhotos = photos();
  const bar = form.querySelector("[data-listing-draft]");
  const status = bar.querySelector("[data-draft-status]");
  const restore = bar.querySelector("[data-draft-restore]");
  const discard = bar.querySelector("[data-draft-discard]");
  const failed = form.dataset.draftError === "true";
  const token = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}`;
  form.elements.namedItem("draftToken").value = token;
  let active = failed,
    submitting = false,
    timer,
    guarding = false;
  const saved = read(key);
  const canRestore =
    saved?.values &&
    names.every((name) => typeof saved.values[name] === "string");
  const message = (text) => {
    if (status.textContent !== text) status.textContent = text;
  };
  const hideActions = () => {
    restore.hidden = true;
    discard.hidden = true;
  };
  function save() {
    clearTimeout(timer);
    if (!active) return;
    try {
      const current = values();
      if (!failed && JSON.stringify(current) === initial) {
        // 恢复成页面初值时，只移除本标签页保存的草稿。
        if (read(key)?.token === token) storage?.removeItem(key);
        message("填写的文字会自动保存");
      } else {
        if (!storage) throw new Error("草稿存储不可用");
        storage.setItem(key, JSON.stringify({ token, values: current }));
        message(failed ? "提交未完成，文字草稿已保留" : "文字草稿已保存");
      }
    } catch {
      message("当前浏览器无法保存草稿，请在离开前提交。");
    }
  }
  const dirty = () =>
    failed ||
    JSON.stringify(values()) !== initial ||
    photos() !== initialPhotos;
  function beforeLeave(event) {
    if (submitting || !dirty()) return;
    save();
    event.preventDefault();
    event.returnValue = "";
  }
  function updateGuard() {
    const needed = !submitting && dirty();
    if (needed === guarding) return;
    guarding = needed;
    if (needed) window.addEventListener("beforeunload", beforeLeave);
    else window.removeEventListener("beforeunload", beforeLeave);
  }
  function changed(event) {
    if (fields.includes(event.target)) {
      active = true;
      hideActions();
      clearTimeout(timer);
      timer = setTimeout(save, 600);
    }
    updateGuard();
  }
  restore.addEventListener("click", () => {
    fields.forEach((field) => {
      field.value = saved.values[field.name];
    });
    active = true;
    hideActions();
    form.elements
      .namedItem("deliveryModes")
      .dispatchEvent(new Event("change", { bubbles: true }));
    save();
    updateGuard();
    fields[0].focus();
  });
  discard.addEventListener("click", () => {
    try {
      storage?.removeItem(key);
    } catch {}
    hideActions();
    message("已舍弃上次草稿，可以重新填写");
  });
  form.addEventListener("input", changed);
  form.addEventListener("change", changed);
  // 图集按钮会调整隐藏的顺序字段，点击处理结束后再核对离开保护。
  form.addEventListener("click", () => queueMicrotask(updateGuard));
  form.addEventListener("submit", (event) => {
    active = true;
    save();
    submitting = true;
    updateGuard();
    queueMicrotask(() => {
      if (event.defaultPrevented) {
        submitting = false;
        updateGuard();
      }
    });
  });
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) save();
  });
  window.addEventListener("pagehide", save);
  window.addEventListener("pageshow", () => {
    submitting = false;
    updateGuard();
  });
  bar.hidden = false;
  if (failed) save();
  else if (canRestore) {
    restore.hidden = false;
    discard.hidden = false;
    message("有上次未提交的文字草稿");
  }
  updateGuard();
})();
