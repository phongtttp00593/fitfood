(function () {

    'use strict';

    function initMenu() {

        const grids = Array.from(document.querySelectorAll('#menuApp .menu-group > .grid'));
        if (!grids.length) return;
        const cards = grids.flatMap(grid => Array.from(grid.children));

        const searchInput = document.getElementById('q');
        const sortSelect = document.getElementById('sort');
        const emptyMessage = document.getElementById('menuEmpty');
        const resetButton = document.getElementById('resetMenuFilters');
        const pagination = document.getElementById('menuPagination');
        const pageLoading = document.getElementById('menuPageLoading');
        const currentPageLabel = document.getElementById('menuCurrentPage');

        const tabs = Array.from(
            document.querySelectorAll('#menuApp .cat-list .tab:not(.tab-link)')
        );

        const priceOptions = Array.from(
            document.querySelectorAll(
                '#menuApp input[name="priceRange"]'
            )
        );

        let selectedCategory = '';
        let selectedPrice = 'all';
        const pageSize = 12;
        let currentPage = 1;
        let pageTimer = null;

        // Tìm kiếm tiếng Việt có dấu và không dấu
        function normalize(value) {

            return String(value || '')
                .toLowerCase()
                .trim()
                .normalize('NFD')
                .replace(/[\u0300-\u036f]/g, '')
                .replace(/đ/g, 'd');

        }

        // Kiểm tra khoảng giá
        function matchesPrice(price) {

            switch (selectedPrice) {

                case 'under50':
                    return price < 50000;

                case '50to100':
                    return price >= 50000 && price <= 100000;

                case '100to200':
                    return price > 100000 && price <= 200000;

                case 'over200':
                    return price > 200000;

                default:
                    return true;
            }

        }

        // Áp dụng toàn bộ điều kiện lọc
        function applyFilters() {

            if (pageTimer !== null) {
                clearTimeout(pageTimer);
                pageTimer = null;
            }
            if (pageLoading) pageLoading.hidden = true;

            const keyword = normalize(
                searchInput ? searchInput.value : ''
            );

            let visibleCards = cards.filter(function (card) {

                const name = normalize(card.dataset.name);
                const category = normalize(card.dataset.cat);
                const description = normalize(card.dataset.description);

                const price = Number(card.dataset.price || 0);

                const categoryMatched =
                    selectedCategory === '__wishlist__'
                        ? card.dataset.wish === 'true'
                        : (!selectedCategory || category === normalize(selectedCategory));

                const searchableText =
                    name + ' ' + category + ' ' + description;

                const keywordMatched =
                    !keyword ||
                    keyword.split(/\s+/).every(function (word) {
                        return searchableText.includes(word);
                    });

                const priceMatched = matchesPrice(price);

                return categoryMatched &&
                       keywordMatched &&
                       priceMatched;

            });

            const sortValue = sortSelect ? sortSelect.value : '';

            // Sắp xếp theo giá
            if (sortValue === 'price_asc') {

                visibleCards.sort(function (a, b) {

                    return Number(a.dataset.price || 0)
- Number(b.dataset.price || 0);

                });

            } else if (sortValue === 'price_desc') {

                visibleCards.sort(function (a, b) {

                    return Number(b.dataset.price || 0)
- Number(a.dataset.price || 0);

                });

            // Sắp xếp theo tên
            } else if (sortValue === 'name_asc') {

                visibleCards.sort(function (a, b) {

                    return String(a.dataset.name || '')
                        .localeCompare(
                            String(b.dataset.name || ''),
                            'vi'
                        );

                });

            } else if (sortValue === 'name_desc') {

                visibleCards.sort(function (a, b) {

                    return String(b.dataset.name || '')
                        .localeCompare(
                            String(a.dataset.name || ''),
                            'vi'
                        );

                });

            }

            // Giữ combo và món lẻ theo nhóm, sau đó chia trang trên toàn bộ kết quả.
            visibleCards = grids.flatMap(grid => visibleCards.filter(card => card.parentElement === grid));
            const pageCount = Math.ceil(visibleCards.length / pageSize);
            currentPage = Math.min(currentPage, Math.max(1, pageCount));
            if (currentPageLabel) currentPageLabel.textContent = 'Trang ' + currentPage;
            const start = (currentPage - 1) * pageSize;
            const pageCards = visibleCards.slice(start, start + pageSize);

            // Ẩn tất cả sản phẩm
            cards.forEach(function (card) {

                card.hidden = true;

            });

            // Hiện sản phẩm phù hợp
            pageCards.forEach(function (card) {

                card.hidden = false;

                // Giữ combo và món lẻ trong từng nhóm khi sắp xếp.
                card.parentElement.appendChild(card);

            });

            grids.forEach(function (grid) {
                grid.closest('.menu-group').hidden = !grid.querySelector(':scope > :not([hidden])');

            });

            if (pagination) {
                pagination.replaceChildren();
                pagination.hidden = pageCount <= 1;
                function addPageButton(label, page, disabled, active, ariaLabel) {
                    const button = document.createElement('button');
                    button.type = 'button';
                    button.textContent = label;
                    button.disabled = disabled;
                    button.setAttribute('aria-label', ariaLabel);
                    if (active) {
                        button.classList.add('is-active');
                        button.setAttribute('aria-current', 'page');
                    }
                    button.addEventListener('click', function () {
                        if (page === currentPage || pageTimer !== null) return;
                        if (pageLoading) pageLoading.hidden = false;
                        pageTimer = setTimeout(function () {
                            pageTimer = null;
                            currentPage = page;
                            applyFilters();
                            document.getElementById('menuApp').scrollIntoView({ behavior: 'smooth', block: 'start' });
                        }, 1200);
                    });
                    pagination.appendChild(button);
                }
                addPageButton('←', currentPage - 1, currentPage === 1, false, 'Trang trước');
                for (let page = 1; page <= pageCount; page++) {
                    addPageButton(String(page), page, false, page === currentPage, 'Trang ' + page);
                }
                addPageButton('→', currentPage + 1, currentPage === pageCount, false, 'Trang tiếp theo');
            }

            // Thông báo không tìm thấy sản phẩm
            if (emptyMessage) {

                emptyMessage.hidden =
                    visibleCards.length !== 0;

                emptyMessage.textContent = selectedCategory === 'Combo' &&
                    !cards.some(card => card.dataset.cat === 'Combo')
                    ? 'Hiện chưa có combo đang bán.'
                    : 'Không tìm thấy kết quả phù hợp. Bạn hãy thử thay đổi bộ lọc.';

            }

        }

        // Chọn danh mục
        function selectCategory(tab) {

            selectedCategory = tab.dataset.filter || '';
            currentPage = 1;

            tabs.forEach(function (item) {

                item.classList.remove('on', 'active');

                item.setAttribute(
                    'aria-pressed',
                    'false'
                );

            });

            tab.classList.add('on', 'active');

            tab.setAttribute(
                'aria-pressed',
                'true'
            );

            applyFilters();

        }

        function scrollToMenuTop() {
            const menuApp = document.getElementById('menuApp');
            if (!menuApp) return;
            const targetTop = menuApp.getBoundingClientRect().top + window.scrollY - 88;
            if (window.scrollY > targetTop) {
                window.scrollTo({ top: Math.max(0, targetTop), behavior: 'smooth' });
            }
        }

        tabs.forEach(function (tab) {

            tab.addEventListener('click', function () {

                selectCategory(tab);
                scrollToMenuTop();

            });

        });

        // Lọc theo giá
        priceOptions.forEach(function (option) {

            option.addEventListener('change', function () {

                if (option.checked) {

                    selectedPrice = option.value;
                    currentPage = 1;

                    applyFilters();

                }

            });

        });

        // Tìm kiếm
        if (searchInput) {

            searchInput.addEventListener(
                'input',
                function () { currentPage = 1; applyFilters(); }
            );

        }

        // Sắp xếp
        if (sortSelect) {

            sortSelect.addEventListener(
                'change',
                function () { currentPage = 1; applyFilters(); }
            );

        }

        // Đặt lại toàn bộ bộ lọc
        if (resetButton) {

            resetButton.addEventListener('click', function () {

                selectedCategory = '';
                selectedPrice = 'all';
                currentPage = 1;

                if (searchInput) {

                    searchInput.value = '';

                }

                if (sortSelect) {

                    sortSelect.value = '';

                }

                priceOptions.forEach(function (option) {

                    option.checked = option.value === 'all';

                });

                const allTab = tabs.find(function (tab) {

                    return !tab.dataset.filter;

                });

                if (allTab) {

                    selectCategory(allTab);

                } else {

                    applyFilters();

                }

                // Xóa danh mục cũ trên URL, giữ các tham số khác
                const url = new URL(window.location.href);

                url.searchParams.delete('category');

                window.history.replaceState(
                    {},
                    '',
                    url.toString()
                );

            });

        }

        // Nhận danh mục khi chuyển từ trang chủ sang
        const initialCategory =
            new URLSearchParams(window.location.search)
                .get('category');

        const initialTab = tabs.find(function (tab) {

            return normalize(tab.dataset.filter)
                === normalize(initialCategory);

        });

        if (initialTab) {

            selectCategory(initialTab);

        } else {

            applyFilters();

        }

        window.addEventListener('pageshow', function (event) {
            if (event.persisted) {
                window.location.reload();
            }
        });

    }

    if (document.readyState === 'loading') {

        document.addEventListener(
            'DOMContentLoaded',
            initMenu
        );

    } else {

        initMenu();

    }

})();
document.querySelectorAll('.combo-dialog input[name="options"][data-calories]')
    .forEach(FitFoodVariants.showInfo);

function openCombo(button, buying) {
    const dialog = button.closest('article').querySelector('dialog');
    const form = dialog.querySelector('form');
    form.reset();
    form.hidden = !buying;
    form.previousElementSibling.hidden = buying;
    updateCombo(form);
    dialog.showModal();
}

document.addEventListener('change', (event) => {
    const input = event.target;
    if (!(input instanceof HTMLInputElement)) return;
    if (input.type !== 'checkbox' || input.name !== 'options') return;
    const form = input.closest('.combo-dialog form');
    const group = input.closest('fieldset');
    if (!form || !group) return;

    const limit = Number(group.dataset.limit || 99);
    if (input.checked) {
        if (limit === 1) {
            group.querySelectorAll('input[type="checkbox"]:checked').forEach(other => {
                if (other !== input) other.checked = false;
            });
        } else {
            const checked = group.querySelectorAll('input[type="checkbox"]:checked');
            if (checked.length > limit) {
                input.checked = false;
                const legend = group.querySelector('legend')?.textContent || '';
                updateCombo(form);
                showComboAlert(form, 'Chỉ chọn tối đa ' + limit + ' mục trong nhóm ' + legend);
                return;
            }
        }
    }
    updateCombo(form);
});

function showComboAlert(form, msg) {
    const alertEl = form?.closest('dialog')?.querySelector('[role=alert]');
    if (!alertEl) return;
    clearTimeout(alertEl._timer);
    alertEl.textContent = msg || '';
    if (msg) {
        alertEl._timer = setTimeout(() => {
            alertEl.textContent = '';
        }, 3000);
    }
}

function updateCombo(form, submitting = false) {
    let price = Number(form.dataset.base);
    let calories = 0;
    let error = '';
    form.querySelectorAll('.combo-opt-card').forEach(card => {
        const cb = card.querySelector('input[type="checkbox"]');
        card.classList.toggle('is-selected', Boolean(cb && cb.checked));
    });
    for (const dish of form.querySelectorAll('section')) {
        const dishName = dish.querySelector('.combo-dish-head strong')?.textContent?.trim() || dish.querySelector('strong')?.textContent?.trim() || '';
        const dishTag = dishName ? ' (' + dishName + ')' : '';
        for (const group of dish.querySelectorAll('fieldset')) {
            const checked = group.querySelectorAll(':checked');
            if (checked.length > Number(group.dataset.limit)) {
                error = 'Chỉ chọn tối đa ' + group.dataset.limit + ' mục trong nhóm ' + group.querySelector('legend').textContent + dishTag;
            }
            if (!checked.length && group.dataset.required === 'true') {
                error = 'Vui lòng chọn ' + group.querySelector('legend').textContent + dishTag;
            }
            checked.forEach(option => {
                price += Number(option.dataset.extra);
                calories += Number(option.dataset.calories);
            });
        }
        if (!dish.querySelector(':checked')) error = 'Chọn biến thể cho ' + (dishName || 'món');
    }
    form.querySelector('.variant-energy').textContent = form.querySelector('[data-calories]')
        ? FitFoodVariants.energy(calories, Number(form.elements.quantity.value)) : '';
    form.querySelector('output').value = (price * form.elements.quantity.value).toLocaleString('vi-VN') + ' ₫';
    const warning = FitFoodVariants.stockWarning(form, Number(form.elements.quantity.value));
    form.querySelector('.variant-warning').textContent = warning;
    showComboAlert(form, submitting && !warning ? error : '');
    return !error && !warning;
}

async function handleComboSubmit(event, form) {
    event.preventDefault();
    const isCustomer = document.getElementById('quickAddForm')?.dataset.isCustomer === 'true';
    if (!isCustomer) {
        const isValid = updateCombo(form, false);
        try {
            const entries = Array.from(new FormData(form).entries()).filter(([k]) => k !== '_csrf');
            sessionStorage.setItem('fitfood_pending_cart', JSON.stringify({
                type: 'combo',
                comboId: form.elements.id?.value || '',
                valid: isValid,
                action: form.action,
                entries
            }));
        } catch {}
        window.location.href = '/dang-nhap?next=/menu';
        return false;
    }
    if (!updateCombo(form, true)) return false;

    const submitBtn = form.querySelector('button[type="submit"]');
    if (submitBtn) submitBtn.disabled = true;

    try {
        const response = await fetch(form.action, {
            method: 'POST',
            body: new FormData(form),
            headers: { 'X-Requested-With': 'XMLHttpRequest' },
            credentials: 'same-origin'
        });
        if (response.status === 401 || (response.redirected && response.url.includes('/dang-nhap'))) {
            try {
                const entries = Array.from(new FormData(form).entries()).filter(([k]) => k !== '_csrf');
                sessionStorage.setItem('fitfood_pending_cart', JSON.stringify({ action: form.action, entries }));
            } catch {}
            window.location.href = '/dang-nhap?next=/menu';
            return false;
        }
        if (response.status !== 204) {
            let msg = 'Không thể thêm combo vào giỏ hàng.';
            try {
                const data = await response.json();
                if (data && data.message) msg = data.message;
            } catch {}
            if (form.closest('dialog')?.querySelector('[role=alert]')) {
                showComboAlert(form, msg);
            } else {
                window.showMenuCartToast?.(msg, true);
            }
            return false;
        }
        await window.syncCartBadgeFromServer?.(true);
        const dialog = form.closest('dialog');
        const thumbImg = dialog?.closest('article')?.querySelector('.thumb img');
        try {
            window.flyToCart?.(thumbImg);
        } finally {
            dialog?.close();
            window.showMenuCartToast?.('Đã thêm combo vào giỏ hàng.');
        }
    } catch {
        window.showMenuCartToast?.('Không thể kết nối để thêm combo vào giỏ hàng.', true);
    } finally {
        if (submitBtn) submitBtn.disabled = false;
    }
    return false;
}

window.toggleWishlist = async function (btn, productId) {
    const csrfInput = document.querySelector('input[name="_csrf"]') || document.querySelector('meta[name="_csrf"]');
    const token = csrfInput ? (csrfInput.value || csrfInput.getAttribute('content') || '') : '';
    const formData = new FormData();
    formData.append('productId', productId);
    if (token) formData.append('_csrf', token);

    try {
        const res = await fetch('/wishlist/toggle', {
            method: 'POST',
            body: formData,
            credentials: 'same-origin'
        });
        if (res.status === 401) {
            window.location.href = '/dang-nhap';
            return;
        }
        const data = await res.json();
        if (!data || !data.ok) return;
        btn.classList.toggle('is-liked', Boolean(data.liked));
        btn.setAttribute('aria-pressed', data.liked ? 'true' : 'false');
        btn.textContent = data.liked ? '♥' : '♡';
        const cardWrap = btn.closest('[data-cat]');
        if (cardWrap) cardWrap.dataset.wish = data.liked ? 'true' : 'false';
        window.showMenuCartToast?.(data.liked ? 'Đã lưu vào món yêu thích.' : 'Đã bỏ khỏi món yêu thích.');
    } catch {
        window.showMenuCartToast?.('Không thể cập nhật yêu thích.', true);
    }
};
