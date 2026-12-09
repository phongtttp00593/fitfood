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

  if (
    !province ||
    !ward ||
    !street ||
    !address ||
    !fee ||
    !distance ||
    !subtotal ||
    !total
  ) {
    return;
  }

  const form = address.form;
  const submitButton = form.querySelector('button[type="submit"]');

  let timer;
  let requestController;
  let requestId = 0;
  let shippingFee = null;
  let calculatedAddress = "";

  function formatMoney(value) {
    return Number(value).toLocaleString("vi-VN") + " đ";
  }

  function updateTotal() {
    if (shippingFee === null) {
      total.textContent = "Chưa xác định";
      return;
    }

    const subtotalValue = Number(subtotal.dataset.value || 0);

    const discountValue = discount
      ? Number(discount.textContent.replace(/[^\d]/g, ""))
      : 0;

    const finalTotal = Math.max(0, subtotalValue - discountValue) + shippingFee;

    total.textContent = formatMoney(finalTotal);
  }

  function setSubmitEnabled(enabled) {
    if (submitButton) {
      submitButton.disabled = !enabled;
      submitButton.style.opacity = enabled ? "1" : "0.6";
      submitButton.style.cursor = enabled ? "pointer" : "not-allowed";
    }
  }

  async function calculateShipping(id) {
    const fullAddress = address.value.trim();

    if (
      !province.value ||
      !ward.value ||
      !street.value.trim() ||
      !fullAddress
    ) {
      fee.textContent = "Chưa xác định";
      distance.textContent = "Vui lòng nhập đầy đủ địa chỉ";
      return;
    }

    fee.textContent = "Đang tính...";
    distance.textContent = "Đang xác định khoảng cách...";
    total.textContent = "Đang tính...";

    requestController = new AbortController();

    try {
      const response = await fetch(
        "/api/shipping/calculate?address=" + encodeURIComponent(fullAddress),
        {
          signal: requestController.signal,
          cache: "no-store",
        },
      );

      const data = await response.json();

      if (id !== requestId || fullAddress !== address.value.trim()) {
        return;
      }

      if (!response.ok || data.error) {
        throw new Error(data.error || "Không thể tính phí vận chuyển");
      }

      shippingFee = Number(data.shippingFee);

      if (!Number.isFinite(shippingFee) || shippingFee < 0) {
        throw new Error("Phí vận chuyển không hợp lệ");
      }

      calculatedAddress = fullAddress;

      fee.textContent = formatMoney(shippingFee);

      distance.textContent = "Khoảng cách: " + data.distanceKm + " km";

      distance.style.color = "#16a34a";

      updateTotal();

      setSubmitEnabled(true);
    } catch (error) {
      if (error.name === "AbortError" || id !== requestId) {
        return;
      }

      shippingFee = null;
      calculatedAddress = "";

      fee.textContent = "Không xác định";
      distance.textContent = error.message;
      distance.style.color = "#dc2626";

      total.textContent = "Chưa xác định";

      setSubmitEnabled(false);
    }
  }

  function scheduleCalculation() {
    clearTimeout(timer);

    if (requestController) {
      requestController.abort();
    }

    const id = ++requestId;

    shippingFee = null;
    calculatedAddress = "";

    setSubmitEnabled(false);

    fee.textContent = "Chưa xác định";
    distance.textContent = "";
    total.textContent = "Chưa xác định";

    timer = setTimeout(function () {
      calculateShipping(id);
    }, 1000);
  }

  // Tu dong tinh khi thay doi tinh/thanh
  province.addEventListener("change", scheduleCalculation);

  // Tu dong tinh khi thay doi phuong/xa
  ward.addEventListener("change", scheduleCalculation);

  // Tu dong tinh khi nhap so nha, ten duong
  street.addEventListener("input", scheduleCalculation);

  street.addEventListener("change", scheduleCalculation);

  // Theo doi dia chi duoc cap nhat boi address picker
  const addressPreview = document.getElementById("checkoutAddressPreview");

  if (addressPreview) {
    const addressObserver = new MutationObserver(function () {
      if (
        shippingFee !== null &&
        normalizeAddress(address.value) === normalizeAddress(calculatedAddress)
      ) {
        return;
      }

      scheduleCalculation();
    });

    addressObserver.observe(addressPreview, {
      childList: true,
      subtree: true,
      characterData: true,
    });
  }

  // Cap nhat tong tien khi voucher thay doi
  if (discount) {
    const discountObserver = new MutationObserver(updateTotal);

    discountObserver.observe(discount, {
      childList: true,
      subtree: true,
      characterData: true,
    });
  }

  // Khong cho dat hang khi chua tinh duoc phi ship
  function normalizeAddress(value) {
    return String(value || "")
      .normalize("NFC")
      .trim()
      .toLowerCase()
      .replace(/\s*,\s*/g, ",")
      .replace(/\s+/g, " ");
  }

  form.addEventListener("submit", function (event) {
    const currentAddress = normalizeAddress(address.value);
    const savedAddress = normalizeAddress(calculatedAddress);

    if (shippingFee === null || currentAddress !== savedAddress) {
      event.preventDefault();

      scheduleCalculation();

      alert("Địa chỉ đang được kiểm tra lại. Vui lòng thử lại.");
      return;
    }

    console.log("Phi ship:", shippingFee);
    console.log("Dia chi:", address.value);
    console.log("Cho phep dat hang");
  });

  // Cap nhat tong tien khi voucher tinh xong
  window.addEventListener("fitfood:promotion-updated", function () {
    updateTotal();
    setSubmitEnabled(shippingFee !== null);
  });

  // Tu dong tinh khi vao trang thanh toan
  scheduleCalculation();
});
