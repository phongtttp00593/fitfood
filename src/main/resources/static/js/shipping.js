document.addEventListener("DOMContentLoaded", function () {
  const address = document.getElementById("checkoutDeliveryAddress");
  const fee = document.getElementById("shippingFee");
  const distance = document.getElementById("shippingDistance");
  const subtotal = document.getElementById("checkoutSubtotal");
  const discount = document.getElementById("checkoutDiscountAmount");
  const total = document.getElementById("checkoutFinalTotal");
  const status = document.getElementById("locationStatus");
  const quotedFee = document.getElementById("quotedShippingFee");
  const latitude = document.getElementById("shippingLatitude");
  const longitude = document.getElementById("shippingLongitude");
  if (!address || !fee || !distance || !subtotal || !total || !quotedFee || !latitude || !longitude) return;

  const form = address.form;
  const submit = form.querySelector('button[type="submit"]');
  let shippingFee = null;
  const points = document.getElementById("memberPoints");
  const ticket = document.getElementById("rewardTicket");
  if (ticket) ticket.addEventListener("change", updateTotal);
  if (points) {
    document.getElementById("useAllPoints").addEventListener("click", () => {
      points.value = points.dataset.balance;
      updateTotal();
    });
    points.addEventListener("input", updateTotal);
    points.addEventListener("keydown", event => {
      if (event.key === "Enter") event.preventDefault();
    });
  }

  function updateTotal() {
    const subtotalValue = Number(subtotal.dataset.value || 0);
    const discountValue = discount ? Number(discount.textContent.replace(/[^\d]/g, "")) : 0;
    let remaining = Math.max(0, subtotalValue - discountValue);
    if (ticket) {
      const option = ticket.selectedOptions[0];
      const minimum = Number(option?.dataset.minimum || 0);
      const eligible = remaining >= minimum;
      const saving = eligible ? Number(option?.dataset.amount || 0) : 0;
      const message = eligible ? "" :
        "Tiền món sau khuyến mãi còn thiếu " +
        (minimum - remaining).toLocaleString("vi-VN") + " đ để áp dụng voucher.";
      ticket.setCustomValidity(message);
      document.getElementById("ticketMessage").textContent = message;
      document.getElementById("ticketSaved").textContent =
        (saving ? "−" : "") + saving.toLocaleString("vi-VN") + " đ";
      remaining -= saving;
    }
    if (points) {
      const limit = Math.max(0, Number(points.dataset.balance));
      points.max = String(limit);
      const requested = Math.min(limit, Math.max(0, Math.floor(points.valueAsNumber || 0)));
      if (points.value !== "" && points.valueAsNumber !== requested) points.value = String(requested);
      const used = Math.min(requested, Math.max(0, Math.floor(remaining / 1000)));
      document.getElementById("pointLimit").textContent = requested
        ? "Dùng " + used.toLocaleString("vi-VN") + " điểm. Sau khi đặt hàng còn " +
          (limit - used).toLocaleString("vi-VN") + " điểm."
        : "";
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

  function fail(message, guidance) {
    shippingFee = null;
    quotedFee.value = "";
    latitude.value = "";
    longitude.value = "";
    fee.textContent = "Chưa xác định";
    distance.textContent = message;
    distance.style.color = "#dc2626";
    if (status) {
      status.textContent = guidance || "Vui lòng cho phép truy cập vị trí và tải lại trang để tính phí ship.";
      status.style.color = "#dc2626";
    }
    if (submit) submit.disabled = true;
    updateTotal();
  }

  async function calculateLocation(position) {
    const lat = position.coords.latitude;
    const lng = position.coords.longitude;
    distance.textContent = "Đang tính khoảng cách từ vị trí hiện tại...";
    try {
      const query = new URLSearchParams({ lat: lat, lng: lng });
      const response = await fetch("/api/shipping/location?" + query, { cache: "no-store" });
      const data = await response.json();
      if (!response.ok || data.error) throw new Error(data.error || "Không thể tính phí vận chuyển.");
      const amount = Number(data.shippingFee);
      const km = Number(data.distanceKm);
      if (!Number.isFinite(amount) || amount < 0 || !Number.isFinite(km) || km < 0) {
        throw new Error("Dữ liệu vận chuyển không hợp lệ.");
      }
      shippingFee = amount;
      quotedFee.value = String(amount);
      latitude.value = String(lat);
      longitude.value = String(lng);
      fee.textContent = amount.toLocaleString("vi-VN") + " đ";
      distance.textContent = "Theo vị trí hiện tại · " + km + " km";
      distance.style.color = "#16a34a";
      if (status) {
        status.textContent = "Đã tính phí theo vị trí hiện tại. Vui lòng nhập địa chỉ nhận hàng tại vị trí này.";
        status.style.color = "#16a34a";
      }
      if (submit) submit.disabled = false;
      updateTotal();
    } catch (error) {
      fail(error.message || "Không thể tính phí vận chuyển.", "Không thể tính phí ship cho vị trí hiện tại. Vui lòng kiểm tra vị trí hoặc tải lại trang.");
    }
  }

  form.addEventListener("submit", function (event) {
    if (shippingFee === null || !latitude.value || !longitude.value) {
      event.preventDefault();
      if (status) status.textContent = "Chưa tính được phí ship. Vui lòng cho phép truy cập vị trí và tải lại trang.";
    }
  });
  if (discount) new MutationObserver(updateTotal).observe(discount, { childList: true, subtree: true, characterData: true });
  window.addEventListener("fitfood:promotion-updated", updateTotal);

  if (submit) submit.disabled = true;
  updateTotal();
  fee.textContent = "Đang tính...";
  distance.textContent = "Đang lấy vị trí hiện tại...";
  if (status) status.textContent = "Vui lòng cho phép trình duyệt truy cập vị trí để tính phí ship.";
  if (!navigator.geolocation) {
    fail("Thiết bị hoặc trình duyệt không hỗ trợ định vị.");
    return;
  }
  navigator.geolocation.getCurrentPosition(calculateLocation, function (error) {
    fail(error.code === 1 ? "Bạn chưa cho phép truy cập vị trí." : "Không xác định được vị trí hiện tại.");
  }, { enableHighAccuracy: true, timeout: 12000, maximumAge: 60000 });
});
