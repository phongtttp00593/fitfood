(() => {
  const form = document.querySelector(".pa-change");
  if (!form) return;

  const amount = form.elements.namedItem("amount");
  const reason = form.elements.namedItem("reason");
  const balance = Number(form.elements.namedItem("expected").value);
  const output = form.querySelector("output");

  function preview() {
    const delta = amount.valueAsNumber;
    amount.setCustomValidity(delta === 0 ? "Số điểm phải khác 0." : "");
    output.textContent = amount.validity.valid
      ? "Số dư sau điều chỉnh: " + (balance + delta).toLocaleString("vi-VN") + " điểm"
      : "";
  }

  amount.addEventListener("input", preview);
  reason.addEventListener("input", () => {
    reason.setCustomValidity(reason.value.trim().length < 5
      ? "Lý do cần ít nhất 5 ký tự sau khi bỏ khoảng trắng."
      : "");
  });
  form.addEventListener("submit", (event) => {
    preview();
    if (!form.reportValidity() || !window.confirm(output.textContent + ". Xác nhận thay đổi?")) {
      event.preventDefault();
    }
  });
  preview();
})();
