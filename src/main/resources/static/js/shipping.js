document.addEventListener("DOMContentLoaded", function () {
  const province = document.getElementById("checkoutProvinceSelect");
  const ward = document.getElementById("checkoutWardSelect");
  const street = document.getElementById("checkoutStreetAddress");
  const address = document.getElementById("checkoutDeliveryAddress");
  const fee = document.getElementById("shippingFee");
  const distance = document.getElementById("shippingDistance");
  const subtotal = document.getElementById("checkoutSubtotal");
  const discount = document.getElementById("checkoutDiscountAmount");
  const total = document.getElementById("checkoutFinalTotal");
  const status = document.getElementById("locationStatus");
  const quotedFee = document.getElementById("quotedShippingFee");
  if (!province || !ward || !street || !address || !fee || !distance || !subtotal || !total) return;

  const form = address.form;
  const submit = form.querySelector('button[type="submit"]');
  let calculatedAddress = "";
  let shippingFee = null;
  let requestController = null;
  let requestId = 0;
  let calculating = false;
  let calculationTimer;

  function completeAddress() {
    return Boolean(province.value && ward.value && !ward.disabled &&
      street.value.trim().length >= 3 && address.value.trim());
  }

  function refreshControls() {
    if (submit) submit.disabled = calculating || shippingFee === null ||
      !completeAddress() || address.value.trim() !== calculatedAddress;
  }

  function updateTotal() {
    if (shippingFee === null) {
      total.textContent = "Chưa xác định";
      return;
    }
    const subtotalValue = Number(subtotal.dataset.value || 0);
    const discountValue = discount ? Number(discount.textContent.replace(/[^\d]/g, "")) : 0;
    total.textContent = (Math.max(0, subtotalValue - discountValue) + shippingFee).toLocaleString("vi-VN") + " đ";
  }

  function invalidate() {
    clearTimeout(calculationTimer);
    requestId++;
    if (requestController) requestController.abort();
    requestController = null;
    calculating = false;
    shippingFee = null;
    if (quotedFee) quotedFee.value = "";
    calculatedAddress = "";
    fee.textContent = "Chưa xác định";
    distance.textContent = "Nhập đầy đủ địa chỉ để tính phí ship";
    if (status) status.textContent = "";
    updateTotal();
    refreshControls();
  }

  function addressChanged() {
    invalidate();
    if (completeAddress()) {
      distance.textContent = "Đang chờ tính phí ship...";
      calculationTimer = setTimeout(calculateShipping, 1000);
    }
  }

  province.addEventListener("change", addressChanged);
  ward.addEventListener("change", addressChanged);
  street.addEventListener("input", addressChanged);

  async function calculateShipping() {
    if (!completeAddress() || calculating) return;
    clearTimeout(calculationTimer);
    const requestedAddress = address.value.trim();
    const currentRequest = ++requestId;
    requestController = new AbortController();
    calculating = true;
    shippingFee = null;
    if (quotedFee) quotedFee.value = "";
    calculatedAddress = "";
    fee.textContent = "Đang tính...";
    distance.textContent = "Đang xác định khoảng cách...";
    if (status) status.textContent = "Đang tính phí theo địa chỉ giao hàng...";
    updateTotal();
    refreshControls();

    try {
      const response = await fetch("/api/shipping/calculate?address=" + encodeURIComponent(requestedAddress), {
        signal: requestController.signal,
        cache: "no-store",
      });
      const data = await response.json();
      if (currentRequest !== requestId || requestedAddress !== address.value.trim()) return;
      if (!response.ok || data.error) throw new Error(data.error || "Không thể tính phí vận chuyển");
      const amount = Number(data.shippingFee);
      const km = Number(data.distanceKm);
      if (!Number.isFinite(amount) || amount < 0 || !Number.isFinite(km) || km < 0) {
        throw new Error("Dữ liệu vận chuyển không hợp lệ");
      }
      shippingFee = amount;
      if (quotedFee) quotedFee.value = String(amount);
      calculatedAddress = requestedAddress;
      fee.textContent = amount.toLocaleString("vi-VN") + " đ";
      distance.textContent = "Khoảng cách: " + km + " km";
      distance.style.color = "#16a34a";
      if (status) {
        status.textContent = "Đã tính phí theo địa chỉ giao hàng.";
        status.style.color = "#16a34a";
      }
      updateTotal();
    } catch (error) {
      if (error.name === "AbortError" || currentRequest !== requestId) return;
      fee.textContent = "Chưa xác định";
      distance.textContent = error.message;
      distance.style.color = "#dc2626";
      if (status) {
        status.textContent = "Không thể tính phí. Vui lòng kiểm tra địa chỉ và thử lại.";
        status.style.color = "#dc2626";
      }
    } finally {
      if (currentRequest === requestId) {
        calculating = false;
        requestController = null;
        refreshControls();
      }
    }
  }

  form.addEventListener("submit", function (event) {
    if (!completeAddress() || shippingFee === null || calculating || address.value.trim() !== calculatedAddress) {
      event.preventDefault();
      if (status) {
        status.textContent = "Vui lòng nhập đầy đủ địa chỉ và chờ tính phí ship trước khi đặt hàng.";
        status.style.color = "#dc2626";
      }
    }
  });

  if (discount) new MutationObserver(updateTotal).observe(discount, { childList: true, subtree: true, characterData: true });
  window.addEventListener("fitfood:promotion-updated", function () {
    updateTotal();
    refreshControls();
  });
  addressChanged();
});
