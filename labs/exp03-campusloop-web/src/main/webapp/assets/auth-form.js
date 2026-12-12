// 登录表单渐进增强：身份与会话仍由Servlet验证，浏览器只管理交互状态。
(() => {
  let release = () => {};
  function initialize() {
    release();
    const forms = [...document.querySelectorAll("[data-auth-form]")];
    const main = document.querySelector("[data-auth-main]");
    if (!main) return;
    const password = main.elements.namedItem("password");
    const toggle = document.querySelector("[data-password-toggle]");
    const caps = document.querySelector(".auth-caps-lock");
    const feedback = document.querySelector("[data-auth-feedback]");
    const feedbackText = feedback.querySelector("[data-auth-feedback-text]");
    const status = document.querySelector("[data-auth-status]");
    const fields = [...main.querySelectorAll("input:not([type=hidden])")];
    const buttons = forms.map((form) =>
      form.querySelector('button[type="submit"]'),
    );
    const labels = new Map(
      buttons.map((button) => {
        const label = button.querySelector("[data-auth-submit-label]");
        return [button, { label, text: label.textContent }];
      }),
    );
    let pending = false,
      controller = null,
      navigation = null;

    function maskPassword() {
      password.type = "password";
      toggle.setAttribute("aria-pressed", "false");
      toggle.setAttribute("aria-label", "显示密码");
      toggle.querySelector("[data-password-show]").hidden = false;
      toggle.querySelector("[data-password-hide]").hidden = true;
    }

    toggle.hidden = false;
    toggle.addEventListener("click", () => {
      const show = password.type === "password";
      const { selectionStart, selectionEnd } = password;
      password.type = show ? "text" : "password";
      toggle.setAttribute("aria-pressed", String(show));
      toggle.setAttribute("aria-label", show ? "隐藏密码" : "显示密码");
      toggle.querySelector("[data-password-show]").hidden = show;
      toggle.querySelector("[data-password-hide]").hidden = !show;
      password.focus();
      password.setSelectionRange(selectionStart, selectionEnd);
    });
    for (const event of ["keydown", "keyup"]) {
      password.addEventListener(event, (e) => {
        caps.hidden = !e.getModifierState("CapsLock");
      });
    }
    password.addEventListener("blur", () => {
      caps.hidden = true;
    });

    function fieldError(input, message) {
      const note = document.getElementById(`auth-${input.name}-error`);
      note.setAttribute("role", "alert");
      input.setAttribute("aria-invalid", String(Boolean(message)));
      note.textContent = message;
      note.hidden = !message;
    }

    function clearError() {
      feedback.hidden = true;
      feedbackText.textContent = "";
      fields.forEach((input) => fieldError(input, ""));
    }

    function showError(message, field = "") {
      feedbackText.textContent = message;
      const input = fields.find((item) => item.name === field);
      feedback.hidden = Boolean(input);
      if (input) fieldError(input, message);
      (input || feedback).focus();
    }

    for (const input of fields) {
      input.addEventListener("input", () => {
        fieldError(input, "");
        feedback.hidden = true;
      });
    }

    // 捕获原生校验失败，保留HTML约束并将提示写在对应输入项下方。
    let invalidFocus = false;
    main.addEventListener(
      "invalid",
      (event) => {
        event.preventDefault();
        const input = event.target;
        const caption = {
          username:
            main.elements.namedItem("portal").value === "staff"
              ? "工作账号"
              : "学号",
          password: "密码",
          name: "昵称",
          credential: "一次性激活凭据",
        }[input.name];
        const message = input.validity.valueMissing
          ? `请填写${caption}。`
          : input.validity.patternMismatch
            ? "学号请填写8—20位数字。"
            : input.validity.tooShort
              ? "密码请填写8—72个字符。"
              : input.validationMessage;
        fieldError(input, message);
        if (!invalidFocus) {
          invalidFocus = true;
          setTimeout(() => {
            input.focus();
            invalidFocus = false;
          }, 0);
        }
      },
      true,
    );

    function reset() {
      pending = false;
      caps.hidden = true;
      document.body.classList.remove("auth-login-success");
      forms.forEach((form) => form.removeAttribute("aria-busy"));
      buttons.forEach((button) => {
        button.disabled = false;
        button.removeAttribute("aria-busy");
        button.classList.remove("is-pending", "is-success");
        const { label, text } = labels.get(button);
        label.textContent = text;
        const spinner = button.querySelector(".auth-submit-spinner");
        if (spinner) spinner.hidden = true;
      });
      fields.forEach((input) => {
        input.readOnly = false;
      });
      status.textContent = "";
      document.dispatchEvent(
        new CustomEvent("campusloop:auth-busy", { detail: { busy: false } }),
      );
    }

    function begin(form, button) {
      pending = true;
      clearError();
      buttons.forEach((item) => {
        item.disabled = true;
      });
      fields.forEach((input) => {
        input.readOnly = true;
      });
      form.setAttribute("aria-busy", "true");
      button.setAttribute("aria-busy", "true");
      button.classList.add("is-pending");
      button.querySelector(".auth-submit-spinner").hidden = false;
      labels.get(button).label.textContent = "正在验证…";
      status.textContent = "正在验证账号，请稍候。";
      document.dispatchEvent(
        new CustomEvent("campusloop:auth-busy", { detail: { busy: true } }),
      );
    }

    // 直接绑定到表单，先于页面通用提交反馈处理，防止一次提交被重复受理。
    if (window.fetch)
      for (const form of forms) {
        form.addEventListener("submit", async (event) => {
          event.preventDefault();
          if (pending) return;
          const button =
            event.submitter || form.querySelector('button[type="submit"]');
          const payload = new URLSearchParams(new FormData(form));
          const activation = payload.get("action") === "register";
          begin(form, button);
          const requestController = new AbortController();
          controller = requestController;
          const timeout = setTimeout(() => requestController.abort(), 15000);
          try {
            // 隐藏字段action会遮蔽form.action属性，因此始终读取HTML属性。
            const response = await fetch(form.getAttribute("action"), {
              method: "POST",
              credentials: "same-origin",
              headers: { Accept: "application/json" },
              body: payload,
              signal: requestController.signal,
            });
            const result = await response.json();
            if (controller !== requestController) return;
            if (requestController.signal.aborted)
              throw new Error("验证请求已超时");
            if (result.csrf)
              forms.forEach((item) => {
                item.elements.namedItem("csrf").value = result.csrf;
              });
            if (!response.ok) {
              reset();
              showError(result.message, form === main ? result.field : "");
              return;
            }
            const destination = new URL(result.redirect, window.location.href);
            if (
              !result.redirect ||
              destination.origin !== window.location.origin
            )
              throw new Error("登录返回地址无效");
            button.classList.replace("is-pending", "is-success");
            button.querySelector(".auth-submit-spinner").hidden = true;
            labels.get(button).label.textContent = activation
              ? "激活成功"
              : "登录成功";
            status.textContent = result.message;
            document.body.classList.add("auth-login-success");
            navigation = setTimeout(
              () => window.location.assign(destination.href),
              window.matchMedia("(prefers-reduced-motion: reduce)").matches
                ? 0
                : 200,
            );
          } catch (error) {
            if (controller !== requestController) return;
            reset();
            // 请求中断时可能已在服务端完成激活，交由本人核验，避免消耗凭据后自动重发。
            showError(
              activation
                ? "暂时无法确认激活结果，请先尝试学号登录；如仍未激活，再提交一次。"
                : "暂时无法确认登录结果，请检查连接后重试。",
            );
          } finally {
            clearTimeout(timeout);
            if (controller === requestController) controller = null;
          }
        });
      }

    function onPageHide() {
      if (controller) controller.abort();
      controller = null;
      clearTimeout(navigation);
      maskPassword();
    }
    function onPageShow() {
      reset();
      maskPassword();
    }
    window.addEventListener("pagehide", onPageHide);
    window.addEventListener("pageshow", onPageShow);
    // 替换右侧表单时释放旧请求及全局监听，新的表单只绑定一次。
    release = () => {
      const previous = controller;
      controller = null;
      previous?.abort();
      clearTimeout(navigation);
      window.removeEventListener("pagehide", onPageHide);
      window.removeEventListener("pageshow", onPageShow);
      maskPassword();
    };
    if (!feedback.hidden)
      showError(feedbackText.textContent, feedback.dataset.errorField);
  }
  initialize();
  document.addEventListener("campusloop:auth-panel-changed", initialize);
})();
