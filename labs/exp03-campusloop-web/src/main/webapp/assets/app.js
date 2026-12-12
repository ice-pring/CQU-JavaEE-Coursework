"use strict";

// 图集的顺序在页面、文件选择器和提交令牌中同步；第一项始终是封面。
const galleryEditor = document.querySelector("[data-gallery-editor]");
if (galleryEditor) {
  const input = galleryEditor.querySelector("[data-gallery-input]");
  const list = galleryEditor.querySelector("[data-editor-photo-list]");
  const selection = galleryEditor.querySelector("[data-photo-selection]");
  const error = galleryEditor.querySelector("[data-gallery-error]");
  let entries = [...list.querySelectorAll("[data-existing-photo]")].map(
    (card) => ({
      path: card.dataset.existingPhoto,
      url: card.querySelector("img").src,
    }),
  );
  const showError = (message) => {
    error.textContent = message;
    error.hidden = !message;
  };
  const iconButton = (name, label, action) => {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "icon-button";
    button.setAttribute("aria-label", label);
    button.title = label;
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.classList.add("icon");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("aria-hidden", "true");
    const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
    use.setAttribute(
      "href",
      `${galleryEditor.dataset.base}/assets/icons/symbols.svg#${name}`,
    );
    use.setAttribute("width", "24");
    use.setAttribute("height", "24");
    svg.append(use);
    button.append(svg);
    button.addEventListener("click", action);
    return button;
  };
  // 同一份有序图集同时生成预览、文件列表和提交顺序，避免封面显示与实际保存不一致。
  function renderGalleryEditor() {
    const transfer = new DataTransfer();
    const order = [];
    selection.replaceChildren();
    list.replaceChildren();
    entries.forEach((entry, index) => {
      if (entry.file) {
        order.push(`new:${transfer.files.length}`);
        transfer.items.add(entry.file);
      } else {
        order.push(`old:${entry.path}`);
        const keep = document.createElement("input");
        keep.type = "hidden";
        keep.name = "keepPhoto";
        keep.value = entry.path;
        selection.append(keep);
      }
      const card = document.createElement("article");
      card.className = "editor-photo";
      const image = document.createElement("img");
      image.src = entry.url;
      image.alt = `商品照片${index + 1}`;
      const badge = document.createElement("span");
      badge.className = "editor-photo-badge";
      badge.textContent = index === 0 ? "封面" : `${index + 1}`;
      const tools = document.createElement("div");
      tools.className = "editor-photo-tools";
      const move = (offset) => {
        const target = index + offset;
        [entries[index], entries[target]] = [entries[target], entries[index]];
        renderGalleryEditor();
        list.children[target]?.querySelector("button:not(:disabled)")?.focus();
      };
      const previous = iconButton(
        "chevron_left",
        `将第${index + 1}张照片前移`,
        () => move(-1),
      );
      previous.disabled = index === 0;
      const next = iconButton(
        "chevron_right",
        `将第${index + 1}张照片后移`,
        () => move(1),
      );
      next.disabled = index === entries.length - 1;
      const remove = iconButton("close", `移除第${index + 1}张照片`, () => {
        if (entry.file) URL.revokeObjectURL(entry.url);
        entries.splice(index, 1);
        renderGalleryEditor();
        const nextCard = list.children[Math.min(index, entries.length - 1)];
        if (nextCard) nextCard.querySelector("button:not(:disabled)")?.focus();
        else input.focus();
      });
      const cover = document.createElement("button");
      cover.type = "button";
      cover.className = "editor-cover-action";
      cover.textContent = index === 0 ? "当前封面" : "设为封面";
      cover.disabled = index === 0;
      cover.addEventListener("click", () => {
        entries.splice(index, 1);
        entries.unshift(entry);
        renderGalleryEditor();
        list.children[0]?.querySelector("button:not(:disabled)")?.focus();
      });
      tools.append(previous, next, remove);
      card.append(image, badge, tools, cover);
      list.append(card);
    });
    input.files = transfer.files;
    input.required = entries.length === 0;
    galleryEditor.querySelector("[data-photo-order]").value = order.join("|");
    galleryEditor.querySelector("[data-gallery-count]").textContent =
      `${entries.length} / 6张`;
    galleryEditor.querySelector("[data-upload-label]").textContent =
      entries.length === 6
        ? "已选择6张，可移除后添加"
        : entries.length
          ? "继续添加商品照片"
          : "添加商品照片";
    showError("");
  }
  input.addEventListener("change", () => {
    const files = [...input.files];
    let message =
      entries.length + files.length > 6
        ? "商品照片最多6张，请先移除部分照片。"
        : "";
    if (files.some((file) => file.size > 5 * 1024 * 1024))
      message = "单张商品照片请控制在5MiB以内。";
    if (
      files.some(
        (file) => file.type && !["image/jpeg", "image/png"].includes(file.type),
      )
    )
      message = "请选择JPEG或PNG照片。";
    if (!message)
      entries.push(
        ...files.map((file) => ({ file, url: URL.createObjectURL(file) })),
      );
    renderGalleryEditor();
    if (message) showError(message);
  });
  window.addEventListener("pagehide", (event) => {
    if (!event.persisted)
      entries
        .filter((entry) => entry.file)
        .forEach((entry) => URL.revokeObjectURL(entry.url));
  });
  renderGalleryEditor();
}

// 详情、审核和订单共用只读图集；订单缩略图直接打开当时的大图快照。
document.querySelectorAll("[data-gallery]").forEach((gallery) => {
  const thumbnails = [...gallery.querySelectorAll("[data-gallery-index]")];
  const main = gallery.querySelector("[data-gallery-main]");
  const large = gallery.querySelector("[data-gallery-large]");
  const dialog = gallery.querySelector("[data-gallery-dialog]");
  let current = 0;
  const display = (index) => {
    current = (index + thumbnails.length) % thumbnails.length;
    const source = thumbnails[current].querySelector("img");
    main.src = source.src;
    large.src = source.src;
    large.alt = source.alt;
    thumbnails.forEach((button, i) => {
      button.classList.toggle("selected", i === current);
      button.setAttribute("aria-pressed", String(i === current));
    });
    gallery.querySelector("[data-gallery-counter]").textContent =
      `${current + 1} / ${thumbnails.length}`;
    gallery.querySelector("[data-gallery-large-counter]").textContent =
      `${current + 1} / ${thumbnails.length}`;
  };
  thumbnails.forEach((button, index) =>
    button.addEventListener("click", () => {
      display(index);
      if (gallery.classList.contains("snapshot-gallery")) dialog.showModal();
    }),
  );
  gallery.querySelector("[data-gallery-open]").addEventListener("click", () => {
    display(current);
    dialog.showModal();
  });
  gallery
    .querySelectorAll("[data-gallery-step]")
    .forEach((button) =>
      button.addEventListener("click", () =>
        display(current + Number(button.dataset.galleryStep)),
      ),
    );
  gallery.addEventListener("keydown", (event) => {
    if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
      event.preventDefault();
      display(current + (event.key === "ArrowRight" ? 1 : -1));
    }
  });
});

// 授权行复用同一模板；选择系统级权限时同步显示其唯一有效范围。
const grantRows = document.querySelector("[data-grant-rows]");
function updateGrantRow(row) {
  const permission = row.querySelector('[name="grantPermission"]');
  const scope = row.querySelector('[name="grantScope"]');
  const reference = row.querySelector('[name="grantReference"]');
  if (permission.selectedOptions[0]?.dataset.targetKind === "SYSTEM")
    scope.value = "ALL";
  const item = scope.value === "ITEM";
  row.querySelector(".grant-reference").classList.toggle("active", item);
  reference.readOnly = !item;
  reference.required = item;
  if (!item) reference.value = "";
}
grantRows?.querySelectorAll("[data-grant-row]").forEach(updateGrantRow);
document.querySelector("[data-add-grant]")?.addEventListener("click", () => {
  const fragment = document
    .getElementById("grant-row-template")
    .content.cloneNode(true);
  updateGrantRow(fragment.querySelector("[data-grant-row]"));
  grantRows.append(fragment);
});
grantRows?.addEventListener("change", (event) => {
  const row = event.target.closest("[data-grant-row]");
  if (row) updateGrantRow(row);
});
grantRows?.addEventListener("click", (event) => {
  if (event.target.closest("[data-remove-grant]"))
    event.target.closest("[data-grant-row]").remove();
});

const snackbar = document.querySelector("[data-snackbar]");
let toastTimer;
function toast(message) {
  if (!snackbar) return;
  snackbar.querySelector("span").textContent = message;
  snackbar.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => snackbar.classList.remove("show"), 4200);
}
if (snackbar?.querySelector("span").textContent.trim())
  toast(snackbar.querySelector("span").textContent);
snackbar
  ?.querySelector("button")
  .addEventListener("click", () => snackbar.classList.remove("show"));

// 委托给文档，局部更新后的筛选弹窗和商品卡片仍可直接交互。
document.addEventListener("click", (event) => {
  const open = event.target.closest("[data-open-dialog]");
  if (open) document.getElementById(open.dataset.openDialog).showModal();
  const close = event.target.closest("[data-close-dialog]");
  if (close) close.closest("dialog").close();
  if (event.target instanceof HTMLDialogElement) {
    const dialog = event.target;
    const bounds = dialog.getBoundingClientRect();
    if (
      event.target === dialog &&
      dialog.getAttribute("aria-busy") !== "true" &&
      (event.clientX < bounds.left ||
        event.clientX > bounds.right ||
        event.clientY < bounds.top ||
        event.clientY > bounds.bottom)
    )
      dialog.close();
  }
});
document
  .querySelectorAll("[data-auto-submit]")
  .forEach((select) =>
    select.addEventListener("change", () => select.form.requestSubmit()),
  );

// 收藏提交明确的目标状态；服务端保存成功后，再同步图标与读屏状态。
document.addEventListener("submit", async (event) => {
  const form = event.target;
  if (!form.matches("[data-favorite-form]")) return;
  event.preventDefault();
  const button = form.querySelector("button");
  if (button.disabled) return;
  button.disabled = true;
  try {
    const response = await fetch(form.action, {
      method: "POST",
      headers: { Accept: "application/json" },
      body: new URLSearchParams(new FormData(form)),
    });
    if (response.status === 401) {
      const root = new URL(
        "../",
        document.querySelector('script[src*="/assets/app.js"]').src,
      );
      location.href = new URL(
        "login?returnTo=" +
          encodeURIComponent(location.pathname + location.search),
        root,
      ).href;
      return;
    }
    if (!response.ok) throw new Error("收藏暂时未能保存，请稍后重试。");
    const result = await response.json();
    button.classList.toggle("is-saved", result.saved);
    button.setAttribute("aria-pressed", String(result.saved));
    const title = button.getAttribute("aria-label").split("：")[1];
    button.setAttribute(
      "aria-label",
      (result.saved ? "取消收藏" : "收藏") + (title ? "：" + title : "商品"),
    );
    form.elements.saved.value = String(!result.saved);
    const label = button.querySelector("[data-favorite-label]");
    if (label) label.textContent = result.saved ? "已收藏" : "收藏";
    if (!result.saved && location.pathname.endsWith("/favorites")) {
      form.closest(".product-card")?.remove();
      const counter = document.querySelector(".count-label");
      if (counter)
        counter.textContent = `${Math.max(0, parseInt(counter.textContent, 10) - 1)}件商品`;
      if (!document.querySelector(".product-card"))
        document.dispatchEvent(new CustomEvent("campusloop:catalog-refresh"));
    }
    toast(result.saved ? "已加入收藏，喜欢的好物留在这里" : "已移出收藏");
  } catch (error) {
    toast(error.message);
  } finally {
    button.disabled = false;
  }
});

// 表单导航期间显示提交反馈；幂等与并发正确性由服务端负责。
document.addEventListener("submit", (event) => {
  if (
    event.defaultPrevented ||
    event.target.matches("[data-interest-form]") ||
    event.target.method.toLowerCase() !== "post"
  )
    return;
  const button = event.submitter;
  if (!button) return;
  button.disabled = true;
  button.setAttribute("aria-busy", "true");
  setTimeout(() => {
    button.disabled = false;
    button.removeAttribute("aria-busy");
  }, 12000);
});
window.addEventListener("pageshow", () =>
  document.querySelectorAll('[aria-busy="true"]').forEach((button) => {
    button.disabled = false;
    button.removeAttribute("aria-busy");
  }),
);

document.querySelectorAll("[data-back]").forEach((link) =>
  link.addEventListener("click", (event) => {
    if (history.length > 1) {
      event.preventDefault();
      history.back();
    }
  }),
);

// 商品管理弹窗提交用户点击时看到的版本，避免旧页面覆盖已经发生的状态变化。
for (const [action, dialogId] of [
  ["withdraw", "withdraw-dialog"],
  ["delete", "delete-listing-dialog"],
]) {
  document.querySelectorAll(`[data-${action}-id]`).forEach((button) => {
    button.addEventListener("click", () => {
      const dialog = document.getElementById(dialogId);
      dialog.querySelector('[name="id"]').value =
        button.getAttribute(`data-${action}-id`);
      dialog.querySelector('[name="version"]').value =
        button.getAttribute(`data-${action}-version`);
      dialog.querySelector(`[data-${action}-label]`).textContent =
        button.getAttribute(`data-${action}-title`);
      dialog.showModal();
    });
  });
}

const reviewForm = document.querySelector("[data-review-form]");
if (reviewForm) {
  const updateReason = () => {
    const rejected = reviewForm.elements.decision.value === "reject";
    reviewForm.elements.reason.required = rejected;
    reviewForm.querySelector("[data-review-hint]").textContent = rejected
      ? "请明确指出需要补充或纠正的内容，最多500字。"
      : "可补充审核说明，留空时记录信息核对通过。";
  };
  reviewForm
    .querySelectorAll('[name="decision"]')
    .forEach((input) => input.addEventListener("change", updateReason));
  updateReason();
}
document.addEventListener("click", (event) =>
  document.querySelectorAll(".profile-menu[open]").forEach((menu) => {
    if (!menu.contains(event.target)) menu.open = false;
  }),
);

// 报表筛选按类型呈现，真正的范围和任务状态仍由服务端核验。
const exportForm = document.querySelector("[data-export-form]");
if (exportForm) {
  const kind = exportForm.querySelector("[data-export-kind]");
  const reflectKind = () => {
    exportForm.querySelector("[data-export-trades]").hidden =
      kind.value !== "TRADES";
    exportForm.querySelector("[data-export-audit]").hidden =
      kind.value !== "AUDIT";
  };
  kind.addEventListener("change", reflectKind);
  reflectKind();
}
const liveExport = document.querySelector("[data-live-export]");
if (liveExport) {
  let pendingPoll = false;
  const timer = setInterval(async () => {
    if (document.hidden || pendingPoll) return;
    pendingPoll = true;
    try {
      const base = document.body.dataset.base || "";
      const response = await fetch(
        `${base}/exports/status?id=${liveExport.dataset.jobId}`,
        { headers: { Accept: "application/json" }, cache: "no-store" },
      );
      if (
        !response.ok ||
        !response.headers.get("content-type")?.includes("application/json")
      ) {
        clearInterval(timer);
        liveExport.querySelector("[data-job-poll-note]").textContent =
          "会话或权限已更新，请刷新查看";
        return;
      }
      const job = await response.json();
      if (job.terminal || job.status !== liveExport.dataset.jobStatus) {
        clearInterval(timer);
        location.reload();
        return;
      }
      liveExport.querySelector("[data-job-count]").textContent =
        `${job.rows}/${job.total}行`;
      liveExport.querySelector("[data-job-progress]").value =
        job.total > 0
          ? Math.min(99, Math.floor((job.rows * 100) / job.total))
          : 0;
    } catch {
      liveExport.querySelector("[data-job-poll-note]").textContent =
        "连接暂未更新，可手动刷新结果";
    } finally {
      pendingPoll = false;
    }
  }, 1500);
  window.addEventListener("pagehide", () => clearInterval(timer), {
    once: true,
  });
}
