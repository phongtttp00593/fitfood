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
                    !selectedCategory ||
                    category === normalize(selectedCategory);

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

        tabs.forEach(function (tab) {

            tab.addEventListener('click', function () {

                selectCategory(tab);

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
function openCombo(button, buying) {
    const dialog = button.closest('article').querySelector('dialog');
    const form = dialog.querySelector('form');
    form.reset();
    form.hidden = !buying;
    form.previousElementSibling.hidden = buying;
    updateCombo(form);
    dialog.showModal();
}

function updateCombo(form, submitting = false) {
    let price = Number(form.dataset.base);
    let error = '';
    for (const dish of form.querySelectorAll('section')) {
        for (const group of dish.querySelectorAll('fieldset')) {
            const checked = group.querySelectorAll(':checked');
            if (checked.length > Number(group.dataset.limit)) {
                error = 'Chỉ chọn tối đa ' + group.dataset.limit + ' mục trong nhóm ' + group.querySelector('legend').textContent;
            }
            if (!checked.length && group.dataset.required === 'true') {
                error = 'Vui lòng chọn ' + group.querySelector('legend').textContent;
            }
            checked.forEach(option => price += Number(option.dataset.extra));
        }
        if (!dish.querySelector(':checked')) error = 'Chọn biến thể cho ' + dish.querySelector('strong').textContent;
    }
    form.querySelector('output').value = (price * form.elements.quantity.value).toLocaleString('vi-VN') + ' ₫';
    form.querySelector('[role=alert]').textContent = submitting ? error : '';
    return !error;
}
