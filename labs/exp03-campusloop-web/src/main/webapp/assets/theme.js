(() => {
  const key = "campusloop.theme";
  const choices = ["light", "dark", "system"];
  const labels = { light: "浅色", dark: "深色", system: "跟随系统" };
  const root = document.documentElement;
  const system = window.matchMedia("(prefers-color-scheme: dark)");
  const normalize = (value) => (choices.includes(value) ? value : "system");
  const saved = () => {
    try {
      return normalize(localStorage.getItem(key));
    } catch {
      return "system";
    }
  };
  let preference = saved();
  let button, menu, items;
  function apply() {
    const mode =
      preference === "system"
        ? system.matches
          ? "dark"
          : "light"
        : preference;
    // 头部脚本在样式载入前确定主题，避免深色偏好先闪现浅色页面。
    root.dataset.theme = mode;
    root.dataset.themePreference = preference;
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.content = mode === "dark" ? "#0f1513" : "#f4fbf8";
    if (!button) return;
    button.setAttribute(
      "aria-label",
      `外观：${labels[preference]}，当前${labels[mode]}`,
    );
    button.title = `外观：${labels[preference]}`;
    const icon = button.querySelector("use");
    const sprite = icon.getAttribute("href").split("#")[0];
    icon.setAttribute(
      "href",
      `${sprite}#${preference === "system" ? "desktop_windows" : mode === "dark" ? "dark_mode" : "light_mode"}`,
    );
    items.forEach((item) => {
      const selected = item.dataset.themeOption === preference;
      item.setAttribute("aria-checked", String(selected));
      item.tabIndex = selected ? 0 : -1;
    });
  }
  apply();
  system.addEventListener("change", () => {
    if (preference === "system") apply();
  });
  window.addEventListener("storage", (event) => {
    if (event.key === key || event.key === null) {
      preference = saved();
      apply();
    }
  });
  document.addEventListener(
    "DOMContentLoaded",
    () => {
      button = document.querySelector("[data-theme-button]");
      menu = document.querySelector("[data-theme-menu]");
      if (!button || !menu) return;
      items = Array.from(menu.querySelectorAll("[data-theme-option]"));
      const close = (focus = false) => {
        menu.hidden = true;
        button.setAttribute("aria-expanded", "false");
        if (focus) button.focus();
      };
      const open = () => {
        document.querySelectorAll(".profile-menu[open]").forEach((profile) => {
          profile.open = false;
        });
        menu.hidden = false;
        button.setAttribute("aria-expanded", "true");
        items.find((item) => item.dataset.themeOption === preference).focus();
      };
      button.hidden = false;
      apply();
      button.addEventListener("click", () => {
        if (menu.hidden) open();
        else close(true);
      });
      button.addEventListener("keydown", (event) => {
        if (["ArrowDown", "ArrowUp"].includes(event.key)) {
          event.preventDefault();
          open();
        }
      });
      menu.addEventListener("keydown", (event) => {
        const index = items.indexOf(document.activeElement);
        let next;
        if (event.key === "ArrowDown") next = (index + 1) % items.length;
        if (event.key === "ArrowUp")
          next = (index + items.length - 1) % items.length;
        if (event.key === "Home") next = 0;
        if (event.key === "End") next = items.length - 1;
        if (next !== undefined) {
          event.preventDefault();
          items[next].focus();
        }
        if (event.key === "Tab") close(true);
      });
      items.forEach((item) =>
        item.addEventListener("click", () => {
          preference = item.dataset.themeOption;
          try {
            localStorage.setItem(key, preference);
          } catch {
            // 关闭本地存储时，主题仍在当前页面生效。
          }
          apply();
          close(true);
        }),
      );
      document.addEventListener("click", (event) => {
        if (!event.target.closest("[data-theme-control]")) close();
      });
      document.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && !menu.hidden) {
          event.preventDefault();
          close(true);
        }
      });
    },
    { once: true },
  );
})();
