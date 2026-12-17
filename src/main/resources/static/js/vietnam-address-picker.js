(() => {
  "use strict";

  const province = document.getElementById("checkoutProvinceSelect");
  const ward = document.getElementById("checkoutWardSelect");
  const street = document.getElementById("checkoutStreetAddress");
  const address = document.getElementById("checkoutDeliveryAddress");
  const preview = document.getElementById("checkoutAddressPreview");
  if (!address || !province || !ward || !street || !preview) return;

  function updateAddress() {
    const previous = address.value;
    const text = street.value.trim();
    const complete = ward.value && text.length >= 3;
    const full = complete ? [text, ward.selectedOptions[0].text, province.selectedOptions[0].text].join(", ") : "";
    address.value = full.length <= 255 ? full : "";
    preview.textContent = address.value || (full ? "Địa chỉ quá dài, tối đa 255 ký tự." : "Chưa nhập đủ địa chỉ.");
    if (previous !== address.value) address.dispatchEvent(new Event("change"));
  }

  const saved = (address.dataset.savedAddress || "").split(",").map(part => part.trim());
  if (saved.length >= 3 && !street.value && !ward.value) {
    const city = saved.pop();
    const area = saved.pop();
    const match = Array.from(ward.options).find(option => option.value &&
      option.text.localeCompare(area, "vi", { sensitivity: "base" }) === 0);
    if (match && city.endsWith("Hải Phòng")) {
      ward.value = match.value;
      street.value = saved.join(", ");
    }
  }

  ward.addEventListener("change", updateAddress);
  street.addEventListener("input", updateAddress);
  street.addEventListener("change", updateAddress);
  window.addEventListener("pageshow", updateAddress);
  window.FitfoodAddressPicker = {
    validateCheckout() {
      updateAddress();
      return Boolean(address.value);
    }
  };
  updateAddress();
})();
