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

  const btn = document.getElementById("btnGetLocation");
  const status = document.getElementById("locationStatus");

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

  let gpsMode = false;
  let locating = false;

  let gpsProvince = "";
  let gpsWard = "";

  function formatMoney(value) {
    return Number(value).toLocaleString("vi-VN") + " đ";
  }

  function normalizeAddress(value) {
    return String(value || "")
      .normalize("NFC")
      .trim()
      .toLowerCase()
      .replace(/\s*,\s*/g, ",")
      .replace(/\s+/g, " ");
  }

  function setSubmitEnabled(enabled) {
    if (!submitButton) return;

    submitButton.disabled = !enabled;

    submitButton.style.opacity = enabled ? "1" : "0.6";

    submitButton.style.cursor = enabled ? "pointer" : "not-allowed";
  }

  function refreshSubmit() {
    if (locating || shippingFee === null) {
      setSubmitEnabled(false);
      return;
    }

    const validAddress =
      province.value &&
      ward.value &&
      street.value.trim().length >= 3 &&
      address.value.trim();

    const sameAddress = gpsMode
      ? province.value === gpsProvince && ward.value === gpsWard
      : normalizeAddress(address.value) === normalizeAddress(calculatedAddress);

    setSubmitEnabled(Boolean(validAddress && sameAddress));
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

  function displayShipping(data) {
    const value = Number(data.shippingFee);
    const km = Number(data.distanceKm);

    if (
      !Number.isFinite(value) ||
      value < 0 ||
      !Number.isFinite(km) ||
      km < 0
    ) {
      throw new Error("Dữ liệu vận chuyển không hợp lệ");
    }

    shippingFee = value;

    fee.textContent = formatMoney(shippingFee);

    distance.textContent = "Khoảng cách: " + km + " km";

    distance.style.color = "#16a34a";

    updateTotal();
    refreshSubmit();
  }

  function clearShipping(message = "") {
    shippingFee = null;
    calculatedAddress = "";

    fee.textContent = "Chưa xác định";
    distance.textContent = message;
    total.textContent = "Chưa xác định";

    setSubmitEnabled(false);
  }

  // Hủy yêu cầu tính ship đang chạy
  function cancelCalculation() {
    clearTimeout(timer);

    if (requestController) {
      requestController.abort();
    }

    requestId++;
  }

  // Tính phí ship bằng địa chỉ thủ công
  async function calculateShipping(id) {
    const fullAddress = address.value.trim();

    if (
      !province.value ||
      !ward.value ||
      street.value.trim().length < 3 ||
      !fullAddress
    ) {
      clearShipping("Vui lòng nhập đầy đủ địa chỉ");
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

      calculatedAddress = fullAddress;

      displayShipping(data);
    } catch (error) {
      if (error.name === "AbortError" || id !== requestId) {
        return;
      }

      clearShipping(error.message);

      distance.style.color = "#dc2626";
    }
  }

  function scheduleCalculation() {
    if (locating) return;

    // Nếu đang sử dụng GPS và không đổi tỉnh/phường
    // thì giữ phí ship đã tính theo tọa độ
    if (gpsMode && province.value === gpsProvince && ward.value === gpsWard) {
      updateTotal();
      refreshSubmit();
      return;
    }

    gpsMode = false;

    cancelCalculation();
    clearShipping();

    const id = requestId;

    timer = setTimeout(function () {
      calculateShipping(id);
    }, 1000);
  }

  // Thay đổi tỉnh hoặc phường sẽ chuyển về tính thủ công
  function manualLocationChanged() {
    if (locating) return;

    gpsMode = false;

    if (status) {
      status.textContent = "";
    }

    if (btn) {
      btn.textContent = "📍 Sử dụng vị trí hiện tại";
    }

    scheduleCalculation();
  }

  province.addEventListener("change", manualLocationChanged);

  ward.addEventListener("change", manualLocationChanged);

  street.addEventListener("input", scheduleCalculation);

  street.addEventListener("change", scheduleCalculation);

  // ===============================
  // ĐỊNH VỊ GPS TỰ ĐỘNG
  // ===============================

  if (btn && status) {
    btn.addEventListener("click", function () {
      if (locating) return;

      if (!window.isSecureContext) {
        status.textContent = "Vui lòng truy cập bằng HTTPS hoặc localhost.";

        status.style.color = "#dc2626";
        return;
      }

      if (!navigator.geolocation) {
        status.textContent = "Trình duyệt không hỗ trợ định vị.";

        status.style.color = "#dc2626";
        return;
      }

      locating = true;
      gpsMode = false;

      cancelCalculation();
      clearShipping();

      btn.disabled = true;
      province.disabled = true;
      ward.disabled = true;

      btn.textContent = "📍 Đang xác định vị trí...";

      status.textContent = "Đang lấy vị trí hiện tại của bạn...";

      status.style.color = "#64748b";

      navigator.geolocation.getCurrentPosition(
        async function (position) {
          try {
            const lat = position.coords.latitude;
            const lng = position.coords.longitude;

            status.textContent = "Đang tìm thành phố và phường/xã...";

            const response = await fetch(
              "/api/shipping/location?lat=" +
                encodeURIComponent(lat) +
                "&lng=" +
                encodeURIComponent(lng),
              {
                cache: "no-store",
              },
            );

            const data = await response.json();

            if (!response.ok || data.error) {
              throw new Error(data.error || "Không thể xác định vị trí");
            }

            province.disabled = false;

            if (!window.FitfoodAddressPicker) {
              throw new Error("Không tải được bộ chọn địa chỉ");
            }

            await window.FitfoodAddressPicker.selectFromLocation(data);

            gpsProvince = province.value;
            gpsWard = ward.value;

            gpsMode = true;

            displayShipping(data);

            status.style.color = "#16a34a";

            status.textContent =
              "Đã định vị thành công. " + "Vui lòng nhập số nhà và tên đường.";

            btn.textContent = "✓ Đã xác định vị trí";

            street.focus();
          } catch (error) {
            gpsMode = false;

            clearShipping(error.message);

            status.textContent = error.message;
            status.style.color = "#dc2626";

            btn.textContent = "📍 Thử định vị lại";

            console.error(error);
          } finally {
            locating = false;
            btn.disabled = false;

            province.disabled = province.options.length <= 1;

            ward.disabled = !province.value || ward.options.length <= 1;

            refreshSubmit();
          }
        },

        function (error) {
          locating = false;

          btn.disabled = false;

          province.disabled = province.options.length <= 1;

          ward.disabled = !province.value || ward.options.length <= 1;

          btn.textContent = "📍 Thử định vị lại";

          status.style.color = "#dc2626";

          if (error.code === 1) {
            status.textContent = "Bạn chưa cấp quyền truy cập vị trí.";
          } else if (error.code === 2) {
            status.textContent = "Không thể xác định vị trí hiện tại.";
          } else {
            status.textContent = "Hết thời gian định vị. Vui lòng thử lại.";
          }

          scheduleCalculation();
        },

        {
          enableHighAccuracy: true,
          timeout: 20000,
          maximumAge: 0,
        },
      );
    });
  }

  // Theo dõi thay đổi địa chỉ
  const addressPreview = document.getElementById("checkoutAddressPreview");

  if (addressPreview) {
    const observer = new MutationObserver(function () {
      if (locating) return;

      if (gpsMode) {
        refreshSubmit();
        return;
      }

      if (
        shippingFee !== null &&
        normalizeAddress(address.value) === normalizeAddress(calculatedAddress)
      ) {
        return;
      }

      scheduleCalculation();
    });

    observer.observe(addressPreview, {
      childList: true,
      subtree: true,
      characterData: true,
    });
  }

  // Cập nhật tổng tiền khi thay đổi voucher
  if (discount) {
    const observer = new MutationObserver(function () {
      updateTotal();
      refreshSubmit();
    });

    observer.observe(discount, {
      childList: true,
      subtree: true,
      characterData: true,
    });
  }

  window.addEventListener("fitfood:promotion-updated", function () {
    updateTotal();
    refreshSubmit();
  });

  // Kiểm tra trước khi đặt hàng
  form.addEventListener("submit", function (event) {
    if (
      locating ||
      shippingFee === null ||
      !province.value ||
      !ward.value ||
      street.value.trim().length < 3 ||
      !address.value.trim()
    ) {
      event.preventDefault();

      alert("Vui lòng hoàn tất địa chỉ và phí vận chuyển.");

      return;
    }

    if (gpsMode) {
      if (province.value !== gpsProvince || ward.value !== gpsWard) {
        event.preventDefault();
        manualLocationChanged();
      }

      return;
    }

    if (
      normalizeAddress(address.value) !== normalizeAddress(calculatedAddress)
    ) {
      event.preventDefault();

      scheduleCalculation();

      alert("Đang kiểm tra lại phí vận chuyển.");
    }
  });

  scheduleCalculation();
});
