document.addEventListener("DOMContentLoaded", function () {
  const address = document.getElementById("checkoutDeliveryAddress");
  const fee = document.getElementById("shippingFee");
  const distance = document.getElementById("shippingDistance");
  const subtotal = document.getElementById("checkoutSubtotal");
  const discount = document.getElementById("checkoutDiscountAmount");
  const total = document.getElementById("checkoutFinalTotal");
  const status = document.getElementById("locationStatus");
  const quotedFee = document.getElementById("quotedShippingFee");
  const ward = document.getElementById("checkoutWardSelect");
  if (!address || !fee || !distance || !subtotal || !total || !quotedFee || !ward || !status) return;

  const form = address.form;
  const submit = form.querySelector('button[type="submit"]');
  let shippingFee = null;
  const points = document.getElementById("memberPoints");
  const ticket = document.getElementById("rewardTicket");
  if (ticket) ticket.addEventListener("change", updateTotal);
  if (points) {
    document.getElementById("useAllPoints").addEventListener("click", () => {
      points.value = points.max;
      updateTotal();
    });
    points.addEventListener("input", updateTotal);
    points.addEventListener("keydown", event => {
      if (event.key === "Enter") event.preventDefault();
    });
  }

  function updateTotal() {
    submit.disabled = !address.value || shippingFee === null;
    const subtotalValue = Number(subtotal.dataset.value || 0);
    const discountValue = discount ? Number(discount.textContent.replace(/[^\d]/g, "")) : 0;
    let remaining = Math.max(0, subtotalValue - discountValue);
    if (ticket) {
      const option = ticket.selectedOptions[0];
      const minimum = Number(option?.dataset.minimum || 0);
      const requestedTicket = new URLSearchParams(location.search).get("rewardTicket");
      const unavailable = requestedTicket && ticket.value !== requestedTicket;
      const eligible = !unavailable && remaining >= minimum;
      const saving = eligible ? Number(option?.dataset.amount || 0) : 0;
      const message = unavailable ? "Voucher không còn khả dụng. Vui lòng chọn lại trong giỏ hàng." : eligible ? "" :
        "Tiền món còn thiếu " +
        (minimum - remaining).toLocaleString("vi-VN") + " đ để áp dụng voucher.";
      if (!eligible) submit.disabled = true;
      document.getElementById("ticketMessage").textContent = message;
      document.getElementById("ticketSaved").textContent =
        (saving ? "−" : "") + saving.toLocaleString("vi-VN") + " đ";
      remaining -= saving;
    }
    if (points) {
      const balance = Math.max(0, Number(points.dataset.balance));
      const limit = Math.min(balance, Math.max(0, Math.floor(remaining / 1000)));
      points.max = String(limit);
      document.getElementById("useAllPoints").disabled = limit === 0;
      const used = Math.min(limit, Math.max(0, Math.floor(points.valueAsNumber || 0)));
      if (points.value !== "" && points.valueAsNumber !== used) points.value = String(used);
      document.getElementById("pointLimit").textContent =
        "Đơn này dùng tối đa " + limit.toLocaleString("vi-VN") + " điểm." +
        (used ? " Sau khi đặt hàng còn " + (balance - used).toLocaleString("vi-VN") + " điểm." : "");
      remaining -= used * 1000;
      document.getElementById("pointsSaved").textContent =
        (used ? "−" : "") + (used * 1000).toLocaleString("vi-VN") + " đ";
      document.getElementById("pointsEarned").textContent = "+" + Math.floor(remaining / 10000);
    }
    if (shippingFee === null) {
      total.textContent = "Chưa xác định";
      return;
    }
    const freeShipping = document.getElementById("checkoutPromotionCodeInput")?.dataset.freeShipping === "true";
    fee.textContent = freeShipping ? "Miễn phí" : shippingFee.toLocaleString("vi-VN") + " đ";
    total.textContent = (remaining + (freeShipping ? 0 : shippingFee)).toLocaleString("vi-VN") + " đ";
  }

  function refresh() {
    const option = ward.selectedOptions[0];
    const raw = option?.dataset.fee;
    const amount = Number(raw);
    shippingFee = ward.value && raw && Number.isFinite(amount) && amount >= 0 ? amount : null;
    quotedFee.value = shippingFee === null ? "" : String(shippingFee);
    status.style.color = "";
    distance.textContent = "";
    if (!ward.value) {
      status.textContent = "Chọn phường/xã để xem phí giao hàng.";
      fee.textContent = "Chưa xác định";
    } else if (shippingFee === null) {
      status.textContent = "Khu vực này nằm ngoài phạm vi giao hàng của FitFood.";
      status.style.color = "#b42318";
      fee.textContent = "Ngoài phạm vi";
    } else {
      status.textContent = "Phí giao hàng áp dụng chung cho " + option.text + ".";
      distance.textContent = "Theo " + option.text + " · khoảng " +
        Number(option.dataset.km).toLocaleString("vi-VN", { maximumFractionDigits: 2 }) + " km";
    }
    updateTotal();
  }

  form.addEventListener("submit", event => {
    refresh();
    if (submit.disabled) event.preventDefault();
  });
  ward.addEventListener("change", refresh);
  address.addEventListener("change", updateTotal);
  window.addEventListener("pageshow", refresh);
  if (discount) new MutationObserver(updateTotal).observe(discount, { childList: true, subtree: true, characterData: true });
  window.addEventListener("fitfood:promotion-updated", updateTotal);
  refresh();
});
