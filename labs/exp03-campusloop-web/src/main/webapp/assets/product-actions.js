"use strict";

(() => {
  const menu = document.querySelector("#product-actions-menu");
  if (!menu) return;
  let trigger;

  function closeMenu(focus = false) {
    menu.hidden = true;
    trigger?.setAttribute("aria-expanded", "false");
    if (focus) trigger?.focus({ preventScroll: true });
  }

  function openMenu(button) {
    if (trigger === button && !menu.hidden) {
      closeMenu(true);
      return;
    }
    closeMenu();
    trigger = button;
    const owned = button.dataset.owned === "true";
    const seller = menu.querySelector("[data-product-seller]");
    seller.href = `${menu.dataset.base}/seller?id=${button.dataset.sellerId}`;
    seller.hidden = owned;
    menu.querySelector("[data-product-manage]").hidden = !owned;
    menu.querySelector("[data-product-hide]").hidden = owned;
    menu.querySelector('input[name="id"]').value =
      button.closest(".product-card").dataset.listingId;
    menu.hidden = false;
    button.setAttribute("aria-expanded", "true");
    const anchor = button.getBoundingClientRect();
    const bounds = menu.getBoundingClientRect();
    menu.style.left = `${Math.max(8, Math.min(anchor.right - bounds.width, innerWidth - bounds.width - 8))}px`;
    menu.style.top = `${anchor.bottom + 8 + bounds.height <= innerHeight ? anchor.bottom + 8 : Math.max(8, anchor.top - bounds.height - 8)}px`;
    [...menu.querySelectorAll('[role="menuitem"]')]
      .find((item) => !item.hidden)
      ?.focus();
  }

  async function updateSection(url = location.href, push = false) {
    const selector =
      "[data-market-view], [data-seller-products], [data-hidden-view]";
    const current = document.querySelector(selector);
    if (!current) return;
    if (
      current.matches("[data-market-view]") &&
      !document.dispatchEvent(
        new CustomEvent("campusloop:catalog-refresh", { cancelable: true }),
      )
    )
      return;
    const response = await fetch(url, { headers: { Accept: "text/html" } });
    if (!response.ok) throw new Error("列表暂时未能更新，请稍后重试。");
    const page = new DOMParser().parseFromString(
      await response.text(),
      "text/html",
    );
    const next = page.querySelector(selector);
    if (!next) {
      location.assign(response.url);
      return;
    }
    current.replaceWith(document.importNode(next, true));
    if (push) history.pushState(null, "", response.url);
  }

  document.addEventListener("click", (event) => {
    const button = event.target.closest("[data-product-menu]");
    if (button) {
      openMenu(button);
      return;
    }
    if (!menu.contains(event.target)) closeMenu();
    const page = event.target.closest("[data-hidden-view] .pagination a");
    if (
      page &&
      !event.ctrlKey &&
      !event.metaKey &&
      !event.shiftKey &&
      event.button === 0
    ) {
      event.preventDefault();
      updateSection(page.href, true).catch((error) => toast(error.message));
    }
  });
  document.addEventListener("keydown", (event) => {
    if (menu.hidden) return;
    if (event.key === "Escape") {
      event.preventDefault();
      closeMenu(true);
    }
    if (event.key === "Tab") closeMenu(true);
    if (["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) {
      event.preventDefault();
      const items = [...menu.querySelectorAll('[role="menuitem"]')].filter(
        (item) => !item.hidden && !item.disabled,
      );
      const index = items.indexOf(document.activeElement);
      const next =
        event.key === "Home"
          ? 0
          : event.key === "End"
            ? items.length - 1
            : (index + (event.key === "ArrowDown" ? 1 : -1) + items.length) %
              items.length;
      items[next]?.focus();
    }
  });
  window.addEventListener("scroll", () => closeMenu(), true);
  window.addEventListener("resize", () => closeMenu());
  window.addEventListener("popstate", () => {
    if (document.querySelector("[data-hidden-view]"))
      updateSection().catch((error) => toast(error.message));
  });
  document.addEventListener("submit", async (event) => {
    const form = event.target;
    if (!form.matches("[data-interest-form]")) return;
    event.preventDefault();
    const button = form.querySelector("button");
    if (button.disabled) return;
    const body = new URLSearchParams(new FormData(form));
    button.disabled = true;
    closeMenu();
    try {
      // 表单也有名为action的业务字段，提交地址使用HTML属性读取。
      const response = await fetch(form.getAttribute("action"), {
        method: "POST",
        headers: { Accept: "application/json" },
        body,
      });
      if (response.status === 401) {
        location.assign(
          `${menu.dataset.base}/login?returnTo=${encodeURIComponent(location.pathname + location.search)}`,
        );
        return;
      }
      if (!response.ok) throw new Error("商品偏好暂时未能保存，请稍后重试。");
      const result = await response.json();
      await updateSection();
      toast(result.hidden ? "已设为不感兴趣" : "已恢复显示");
    } catch (error) {
      toast(error.message);
    } finally {
      button.disabled = false;
    }
  });
})();
