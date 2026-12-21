(() => {
    'use strict';

    // Both server-paged tickets and lists rendered by Thymeleaf use one-based pages.
    function render(nav, page, total, size, goTo) {
        const pages = Math.max(1, Math.ceil(total / size));
        nav.hidden = pages <= 1;
        nav.replaceChildren();
        if (nav.hidden) return;

        function button(label, target, title, disabled = false) {
            const control = document.createElement('button');
            control.type = 'button';
            control.textContent = label;
            control.setAttribute('aria-label', title);
            control.disabled = disabled;
            if (target === page) control.setAttribute('aria-current', 'page');
            else control.addEventListener('click', () => goTo(target));
            nav.append(control);
        }

        button('‹', page - 1, 'Trang trước', page === 1);
        const first = Math.max(1, Math.min(page - 1, pages - 2));
        if (first > 1) button('1', 1, 'Trang đầu');
        for (let i = first; i <= Math.min(first + 2, pages); i++) {
            button(String(i), i, 'Trang ' + i);
        }
        if (first + 2 < pages) button(String(pages), pages, 'Trang cuối');
        button('›', page + 1, 'Trang sau', page === pages);
    }

    window.renderAdminPagination = render;

    document.querySelectorAll('[data-page-rows]').forEach(nav => {
        const rows = document.querySelectorAll(nav.dataset.pageRows);
        const size = Number(nav.dataset.pageSize);
        const summary = document.getElementById(nav.dataset.summary);
        const url = new URL(location.href);
        const initial = Number(url.searchParams.get('page'));

        function show(page, scroll) {
            const start = (page - 1) * size;
            const end = Math.min(start + size, rows.length);
            rows.forEach((row, i) => { row.hidden = i < start || i >= end; });
            summary.textContent = (rows.length ? (start + 1) + '–' + end + ' / ' : '') +
                rows.length + ' ' + nav.dataset.unit;
            render(nav, page, rows.length, size, next => show(next, true));
            if (scroll) {
                url.searchParams.set('page', page);
                history.replaceState(null, '', url);
                document.querySelector(nav.dataset.pageTop).scrollIntoView({block: 'start'});
            }
        }
        const last = Math.max(1, Math.ceil(rows.length / size));
        show(Number.isInteger(initial) ? Math.max(1, Math.min(initial, last)) : 1, false);
    });
})();
