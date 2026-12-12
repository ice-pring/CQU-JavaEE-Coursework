"use strict";

// 履约选择只控制表单显示，最终方式、地址归属与商品支持范围由服务端核对。
document.querySelectorAll("[data-delivery-choice]").forEach((choice) => {
  const form = choice.closest("form");
  const fields = form.querySelector("[data-courier-fields]");
  const submit = form.querySelector('button[type="submit"]');
  function update() {
    const courier = choice.querySelector("input:checked")?.value === "COURIER";
    fields.hidden = !courier;
    fields.querySelectorAll("select").forEach((field) => {
      field.disabled = !courier;
      field.required = courier;
    });
    if (submit)
      submit.disabled = courier && !fields.querySelector("select option");
  }
  choice.addEventListener("change", update);
  update();
});
document.querySelectorAll("[data-delivery-modes]").forEach((select) => {
  const field = select.form.querySelector("[data-pickup-field]");
  function update() {
    field.hidden = select.value === "COURIER";
    field.querySelector("input").required = !field.hidden;
  }
  select.addEventListener("change", update);
  update();
});
