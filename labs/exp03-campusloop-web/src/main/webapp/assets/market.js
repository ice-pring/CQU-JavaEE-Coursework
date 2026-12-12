"use strict";

(() => {
  const dialog = document.querySelector("[data-random-dialog]");
  const refresh = dialog?.querySelector("[data-random-refresh]");
  const detail = dialog?.querySelector("[data-random-detail]");
  const article = dialog?.querySelector("[data-random-item]");
  const status = dialog?.querySelector("[data-random-status]");
  let currentItem = 0;
  let randomLoading = false;
  // 局部导航保留最后一次请求，较早响应不会覆盖用户后来选择的筛选条件。
  let marketRequest;
  let requestedUrl = location.href;

  // 随机抽取只传递刚展示的商品编号，与集市的筛选条件分开。
  async function randomGood() {
    if (randomLoading) return;
    randomLoading = true;
    refresh.disabled = true;
    status.textContent = "正在寻找好物…";
    status.hidden = !article.hidden;
    status.classList.toggle("is-compact", !article.hidden);
    try {
      const url = new URL(dialog.dataset.endpoint, location.origin);
      if (currentItem) url.searchParams.set("previous", currentItem);
      const response = await fetch(url, {
        headers: { Accept: "application/json" },
      });
      if (response.redirected) {
        location.assign(response.url);
        return;
      }
      if (!response.ok) throw new Error("暂时未能找到好物，请再刷新一次。");
      const { item } = await response.json();
      if (!item) {
        article.hidden = true;
        detail.hidden = true;
        currentItem = 0;
        status.hidden = false;
        status.classList.remove("is-compact");
        status.textContent = "暂时没有可偶遇的好物，稍后再来看看。";
        return;
      }
      const picture = new Image();
      picture.src = item.image;
      await picture.decode().catch(() => {});
      const image = dialog.querySelector("[data-random-image]");
      image.src = item.image;
      image.alt = item.title;
      for (const field of ["title", "price", "category", "condition"]) {
        dialog.querySelector(`[data-random-${field}]`).textContent =
          item[field];
      }
      const original = dialog.querySelector("[data-random-original]");
      original.textContent = `¥${item.originalPrice}`;
      original.hidden = item.originalPrice === item.price;
      dialog.querySelector("[data-random-location]").textContent =
        `${item.campus} · ${item.delivery}`;
      dialog.querySelector("[data-random-seller]").textContent =
        `${item.sellerName}发布`;
      detail.href = item.href;
      currentItem = item.id;
      article.hidden = false;
      detail.hidden = false;
      status.hidden = true;
    } catch (error) {
      status.textContent = error.message;
      status.hidden = false;
    } finally {
      randomLoading = false;
      refresh.disabled = false;
    }
  }

  // 沿用服务端JSP渲染，只替换集市内容；浏览器历史仍使用可直接访问的查询地址。
  async function updateMarket(
    url,
    { push = true, focus = "", scroll = false } = {},
  ) {
    requestedUrl = new URL(url, location.href).href;
    marketRequest?.abort();
    const controller = new AbortController();
    marketRequest = controller;
    const view = document.querySelector("[data-market-view]");
    view.setAttribute("aria-busy", "true");
    try {
      const response = await fetch(url, {
        headers: { Accept: "text/html" },
        signal: controller.signal,
      });
      const page = new DOMParser().parseFromString(
        await response.text(),
        "text/html",
      );
      const next = page.querySelector("[data-market-view]");
      // 会话失效并返回登录页时，直接导航到登录地址。
      if (!next) {
        location.assign(response.url);
        return;
      }
      if (!response.ok) throw new Error("筛选暂时未能更新，请稍后重试。");
      view.replaceWith(document.importNode(next, true));
      document.title = page.title;
      const target = new URL(response.url);
      if (push && target.href !== location.href)
        history.pushState(null, "", target);
      const search = document.querySelector('.top-search input[name="q"]');
      if (search) search.value = target.searchParams.get("q") || "";
      if (focus) document.querySelector(focus)?.focus({ preventScroll: true });
      if (scroll)
        document
          .querySelector(".market-toolbar")
          .scrollIntoView({ block: "start" });
    } catch (error) {
      if (error.name !== "AbortError") toast(error.message);
    } finally {
      if (marketRequest === controller)
        document
          .querySelector("[data-market-view]")
          .removeAttribute("aria-busy");
    }
  }

  function formUrl(form) {
    const url = new URL(form.action);
    url.search = new URLSearchParams(new FormData(form)).toString();
    return url;
  }

  document.addEventListener("click", (event) => {
    if (event.target.closest("[data-random-open]")) {
      dialog.showModal();
      randomGood();
      return;
    }
    const link = event.target.closest(
      ".category-row a, .pagination a, .active-filters a, #filter-dialog .dialog-actions a",
    );
    if (
      !link ||
      !link.closest("[data-market-view]") ||
      event.ctrlKey ||
      event.metaKey ||
      event.shiftKey ||
      event.altKey ||
      event.button !== 0
    )
      return;
    event.preventDefault();
    link.closest("dialog")?.close();
    updateMarket(link.href, { scroll: !!link.closest(".pagination") });
  });
  refresh?.addEventListener("click", randomGood);
  document.addEventListener("change", (event) => {
    if (event.target.matches("[data-market-sort]"))
      updateMarket(formUrl(event.target.form), { focus: "#sort-select" });
  });
  document.addEventListener("submit", (event) => {
    const form = event.target;
    if (!form.matches("#filter-dialog form, .top-search")) return;
    const url = formUrl(form);
    if (url.pathname !== location.pathname) return;
    event.preventDefault();
    form.closest("dialog")?.close();
    updateMarket(url, {
      focus: form.matches("#filter-dialog form")
        ? ".filter-trigger"
        : '.top-search input[name="q"]',
    });
  });
  document.addEventListener("campusloop:catalog-refresh", (event) => {
    event.preventDefault();
    updateMarket(requestedUrl, { push: false });
  });
  window.addEventListener("popstate", () =>
    updateMarket(location.href, { push: false }),
  );
})();
