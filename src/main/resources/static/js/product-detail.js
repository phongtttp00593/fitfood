(function () {
  'use strict';

  var MAX_ADD_QTY = 50;
  var LIMIT_MESSAGE = 'Vượt quá giới hạn: chỉ được thêm tối đa 50 sản phẩm khi thêm vào giỏ hàng.';

  var data = window.fitfoodProduct;
  if (!data) return;

  var quantity = 1;
  var variantBody = document.getElementById('userVariantBody');

  var money = function (value) {
    return new Intl.NumberFormat('vi-VN', {
      maximumFractionDigits: 0
    }).format(value) + 'đ';
  };

  var groups = Array.isArray(data.groups) ? data.groups : [];

  function create(tag, cls, content) {
    var el = document.createElement(tag);
    if (cls) el.className = cls;
    if (content !== undefined) el.textContent = String(content);
    return el;
  }

  function checkedInputs(groupId) {
    if (!variantBody) return [];
    return Array.from(
      variantBody.querySelectorAll('input[data-group-id]')
    ).filter(function (el) {
      return el.dataset.groupId === String(groupId) && el.checked;
    });
  }

  function getExtraPrice() {
    if (!variantBody) return 0;
    var extra = 0;
    variantBody.querySelectorAll('input:checked').forEach(function (input) {
      extra += Number(input.dataset.price || 0);
    });
    return extra;
  }

  function readDisplayedQuantity() {
    var quantityElement = document.getElementById('modalQty');
    if (!quantityElement) return quantity;
    var raw = quantityElement.tagName === 'INPUT'
      ? quantityElement.value
      : quantityElement.textContent;
    var digits = String(raw || '').replace(/\D+/g, '');
    if (!digits) return quantity;
    return parseInt(digits, 10);
  }

  function syncPriceOnly() {
    var basePrice = Number(data.basePrice) || 0;
    var unit = Math.max(0, basePrice + getExtraPrice());

    var basePriceElement = document.getElementById('displayBasePrice');
    var totalElement = document.getElementById('modalTotalPrice');

    if (basePriceElement) basePriceElement.textContent = money(unit);
    if (totalElement) totalElement.textContent = money(unit * quantity);

    var quantityInput = document.getElementById('quantityInput');
    if (quantityInput) quantityInput.value = String(quantity);
  }

  function bindEditableQtyElement() {
    var quantityElement = document.getElementById('modalQty');
    if (!quantityElement || quantityElement.dataset.editableQtyBound === '1') {
      return;
    }
    quantityElement.dataset.editableQtyBound = '1';

    if (quantityElement.tagName === 'INPUT') {
      quantityElement.readOnly = false;
      quantityElement.addEventListener('click', function () {
        quantityElement.select();
      });
      quantityElement.addEventListener('input', function () {
        var digits = String(quantityElement.value || '').replace(/\D+/g, '');
        if (!digits) return;
        var parsed = parseInt(digits, 10);
        if (parsed > MAX_ADD_QTY) {
          alert(LIMIT_MESSAGE);
          quantity = MAX_ADD_QTY;
          quantityElement.value = String(MAX_ADD_QTY);
        } else {
          quantity = Math.max(1, parsed);
        }
        syncPriceOnly();
      });
      quantityElement.addEventListener('blur', function () {
        var parsed = readDisplayedQuantity();
        if (Number.isNaN(parsed) || parsed < 1) {
          quantity = 1;
        } else if (parsed > MAX_ADD_QTY) {
          alert(LIMIT_MESSAGE);
          quantity = MAX_ADD_QTY;
        } else {
          quantity = parsed;
        }
        calculate();
      });
      return;
    }

    // Giữ nguyên thẻ gốc của nhóm (span/div/b...) và bật click để gõ trực tiếp số
    quantityElement.contentEditable = 'true';
    quantityElement.setAttribute('inputmode', 'numeric');
    quantityElement.setAttribute('role', 'spinbutton');
    quantityElement.setAttribute('aria-label', 'Số lượng sản phẩm');
    quantityElement.title = 'Bấm vào để nhập số lượng (tối đa 50)';
    quantityElement.style.cursor = 'text';
    quantityElement.style.outline = 'none';
    quantityElement.style.minWidth = '24px';
    quantityElement.style.display = 'inline-block';

    quantityElement.addEventListener('click', function () {
      var selection = window.getSelection();
      var range = document.createRange();
      range.selectNodeContents(quantityElement);
      selection.removeAllRanges();
      selection.addRange(range);
    });

    quantityElement.addEventListener('keydown', function (event) {
      if (event.key === 'Enter') {
        event.preventDefault();
        quantityElement.blur();
      }
    });

    quantityElement.addEventListener('input', function () {
      var raw = String(quantityElement.textContent || '');
      var digits = raw.replace(/\D+/g, '');
      if (raw !== digits) {
        quantityElement.textContent = digits;
      }
      if (!digits) return;

      var parsed = parseInt(digits, 10);
      if (parsed > MAX_ADD_QTY) {
        alert(LIMIT_MESSAGE);
        quantity = MAX_ADD_QTY;
        quantityElement.textContent = String(MAX_ADD_QTY);
      } else {
        quantity = Math.max(1, parsed);
      }
      syncPriceOnly();
    });

    quantityElement.addEventListener('blur', function () {
      var digits = String(quantityElement.textContent || '').replace(/\D+/g, '');
      var parsed = digits ? parseInt(digits, 10) : 1;
      if (Number.isNaN(parsed) || parsed < 1) {
        quantity = 1;
      } else if (parsed > MAX_ADD_QTY) {
        alert(LIMIT_MESSAGE);
        quantity = MAX_ADD_QTY;
      } else {
        quantity = parsed;
      }
      calculate();
    });
  }

  function calculate() {
    bindEditableQtyElement();
    syncPriceOnly();

    var quantityElement = document.getElementById('modalQty');
    if (quantityElement) {
      if (quantityElement.tagName === 'INPUT') {
        quantityElement.value = String(quantity);
      } else {
        quantityElement.textContent = String(quantity);
      }
    }
  }

  function buildVariants() {
    if (!variantBody) return;
    variantBody.replaceChildren();

    if (!groups.length) {
      variantBody.appendChild(create('p', '', 'Món ăn này chưa có tùy chọn bổ sung.'));
      calculate();
      return;
    }

    groups.forEach(function (group) {
      var options = (group.options || []).filter(function (opt) {
        return opt.is_available === true || opt.is_available === 1;
      });

      var wrapper = create('div');
      wrapper.style.marginBottom = '14px';

      var heading = create('div', '', group.group_name);
      heading.style.cssText = 'font-weight:600;margin-bottom:7px;color:#334155';
      heading.appendChild(create('small', '', group.is_required ? ' (Bắt buộc)' : ' (Tùy chọn)'));
      wrapper.appendChild(heading);

      var defaults = options.filter(function (opt) {
        return opt.is_default === true || opt.is_default === 1;
      });

      var max = group.allow_multiple ? Math.max(1, Number(group.max_select) || 1) : 1;

      options.forEach(function (opt, idx) {
        var label = create('label');
        label.style.cssText =
          'display:flex;justify-content:space-between;gap:10px;' +
          'align-items:center;padding:9px;background:#fff;' +
          'border:1px solid #cbd5e1;border-radius:7px;' +
          'margin-bottom:6px;cursor:pointer';

        var left = create('span');
        left.style.cssText = 'display:flex;align-items:center;gap:8px';

        var input = create('input');
        input.type = group.allow_multiple ? 'checkbox' : 'radio';
        input.name = 'variant_' + group.id;
        input.value = opt.id;
        input.dataset.groupId = String(group.id);
        input.dataset.price = String(opt.extra_price || 0);
        input.dataset.optionName = String(opt.option_name || '');

        var isDefault = opt.is_default === true || opt.is_default === 1;
        input.checked = isDefault || (!defaults.length && group.is_required && idx === 0);

        if (group.allow_multiple && idx >= max && input.checked) {
          input.checked = false;
        }

        input.addEventListener('change', function () {
          if (group.allow_multiple && checkedInputs(group.id).length > max) {
            input.checked = false;
            alert('Chỉ được chọn tối đa ' + max + ' tùy chọn.');
          }
          calculate();
        });

        left.appendChild(input);
        left.appendChild(create('span', '', opt.option_name));

        var price = Number(opt.extra_price || 0);
        var labelPrice = price === 0
          ? 'Miễn phí'
          : (price > 0 ? '+' : '-') + money(Math.abs(price));

        var right = create('strong', '', labelPrice);
        right.style.whiteSpace = 'nowrap';

        label.appendChild(left);
        label.appendChild(right);
        wrapper.appendChild(label);
      });

      if (!options.length) {
        wrapper.appendChild(create('p', '', 'Hiện chưa có tùy chọn khả dụng.'));
      }

      variantBody.appendChild(wrapper);
    });

    calculate();
  }

  window.changeQty = function (step) {
    var next = quantity + Number(step);
    if (next > MAX_ADD_QTY) {
      alert(LIMIT_MESSAGE);
      quantity = MAX_ADD_QTY;
      calculate();
      return;
    }
    quantity = Math.max(1, next);
    calculate();
  };

  window.addToCartWithVariants = async function () {
    if (!data.id) {
      alert('Không xác định được sản phẩm.');
      return;
    }

    var currentQty = readDisplayedQuantity();
    if (!Number.isNaN(currentQty) && currentQty > MAX_ADD_QTY) {
      alert(LIMIT_MESSAGE);
      quantity = MAX_ADD_QTY;
      calculate();
      return;
    }
    quantity = Number.isNaN(currentQty) || currentQty < 1 ? 1 : currentQty;
    calculate();

    for (var i = 0; i < groups.length; i++) {
      var group = groups[i];
      if (
        (group.is_required === true || group.is_required === 1) &&
        checkedInputs(group.id).length === 0
      ) {
        alert('Vui lòng chọn: ' + group.group_name);
        return;
      }
    }

    var form = document.getElementById('addToCartForm') ||
      document.querySelector('form[action*="/cart/add"]');

    if (!form) {
      form = document.createElement('form');
      form.method = 'POST';
      form.acceptCharset = 'UTF-8';
      form.action = '/cart/add';
      form.style.display = 'none';
      document.body.appendChild(form);
    }
    form.acceptCharset = 'UTF-8';

    function setHidden(name, value) {
      var input = form.querySelector('input[name="' + name + '"]');
      if (!input) {
        input = document.createElement('input');
        input.type = 'hidden';
        input.name = name;
        form.appendChild(input);
      }
      input.value = String(value);
    }

    setHidden('productId', data.id);
    setHidden('unitPrice', Number(data.originalPrice || data.basePrice) + getExtraPrice());
    setHidden('quantity', quantity);

    var foodNoteInput = document.getElementById('userFoodNote');
    setHidden('foodNote', foodNoteInput ? foodNoteInput.value.trim() : '');

    // Thu thập tất cả các biến thể đã chọn để gửi lên server
    var selectedVariantNames = [];
    if (variantBody) {
      variantBody.querySelectorAll('input:checked').forEach(function (input) {
        var optName = input.dataset.optionName;
        if (!optName && input.nextElementSibling) {
          optName = input.nextElementSibling.textContent.trim();
        }
        if (optName) {
          selectedVariantNames.push(optName);
        }
      });
    }
    setHidden('variantName', selectedVariantNames.join(', '));

    var csrfParameterMeta = document.querySelector('meta[name="_csrf_parameter"]');
    var csrfParameter = csrfParameterMeta && csrfParameterMeta.content ? csrfParameterMeta.content : '_csrf';
    var csrfInput = form.querySelector('input[name="' + csrfParameter + '"]');
    if (!csrfInput || !csrfInput.value) {
      var pageCsrfInput = document.querySelector('input[name="' + csrfParameter + '"]');
      var csrfMeta = document.querySelector('meta[name="_csrf"]');
      var csrfToken = pageCsrfInput && pageCsrfInput.value
        ? pageCsrfInput.value
        : (csrfMeta ? csrfMeta.content : '');

      if (csrfToken) {
        setHidden(csrfParameter, csrfToken);
      } else {
        alert('Không lấy được mã bảo vệ phiên đăng nhập. Vui lòng tải lại trang rồi thử lại.');
        return;
      }
    }

    var button = document.querySelector('.pdp-add');
    var message = document.getElementById('productCartMessage');
    if (button && button.disabled) return;
    if (button) button.disabled = true;
    if (message) message.textContent = '';

    try {
      var body = new URLSearchParams(new FormData(form));
      body.set('stayOnMenu', 'true');
      var response = await fetch(form.action, { method: 'POST', body: body });
      if (response.status === 401 || (response.redirected && new URL(response.url).pathname === '/dang-nhap')) {
        window.location.assign(response.redirected ? response.url : '/dang-nhap');
        return;
      }
      if (response.status !== 204) {
        if (message) message.textContent = response.status === 409
          ? 'Vượt quá giới hạn: giỏ hàng chỉ được thêm tối đa 25 sản phẩm.'
          : response.status === 400 ? LIMIT_MESSAGE
          : 'Không thể thêm món vào giỏ hàng. Vui lòng thử lại.';
        return;
      }
      if (message) message.textContent = 'Đã thêm món vào giỏ hàng.';
      if (window.flyToCart) window.flyToCart(document.querySelector('.pdp-photo img'), null, button);
      try {
        var cartResponse = await fetch('/cart', { credentials: 'same-origin', cache: 'no-store' });
        if (cartResponse.ok && !cartResponse.redirected) {
          var cartPage = new DOMParser().parseFromString(await cartResponse.text(), 'text/html');
          var serverBadge = cartPage.querySelector('.ff-cart-badge');
          var badge = document.querySelector('.ff-cart-badge');
          if (badge && serverBadge) {
            var count = parseInt(serverBadge.getAttribute('data-server-cart-count'), 10);
            if (Number.isFinite(count)) {
              badge.textContent = count > 0 ? String(count) : '';
              badge.hidden = count <= 0;
              badge.setAttribute('data-server-cart-count', String(count));
            }
          }
        }
      } catch (ignored) {
        // The cart was added successfully; the count will refresh on the next page load.
      }
    } catch (error) {
      if (message) message.textContent = 'Không thể kết nối để thêm món vào giỏ hàng. Vui lòng thử lại.';
    } finally {
      if (button) button.disabled = false;
    }
  };

  buildVariants();
})();
