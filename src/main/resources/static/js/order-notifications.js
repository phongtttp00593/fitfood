(() => {
    const widget = document.querySelector('.ff-order-notifications');
    if (!widget) return;

    const ordersBadge = document.getElementById('admOrdersUnreadBadge');
    const supportBadge = document.getElementById('admSupportUnreadBadge');
    const toast = document.getElementById('ffOrderToastTop');
    const toastLink = document.getElementById('ffOrderToastLink');
    const toastClose = document.getElementById('ffOrderToastClose');
    const drawer = document.getElementById('ffNotifDrawer');
    const backdrop = document.getElementById('ffNotifBackdrop');
    const drawerClose = document.getElementById('ffNotifClose');
    const notifList = document.getElementById('ffNotifList');
    const { endpoint, ordersUrl, supportUrl, role, csrfHeader, csrfToken } = widget.dataset;
    // Đưa toast, backdrop và cột thông báo thẳng ra body để không bao giờ bị kẹt/cắt trong sidebar
    if (toast) document.body.appendChild(toast);
    if (backdrop) document.body.appendChild(backdrop);
    if (drawer) document.body.appendChild(drawer);
    const isAdmin = role === 'admin';
    const isOrdersListPage = Boolean(ordersUrl)
        && window.location.pathname.replace(/\/+$/, '') === ordersUrl.replace(/\/+$/, '');
    const SEEN_TOAST_KEY = 'ff_admin_toast_seen_unread';
    const SEEN_SUPPORT_TOAST_KEY = 'ff_admin_toast_seen_support';
    const dateFormat = new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short' });
    let lastUnread = null;
    let lastMaxOrderId = null;
    let lastSupportUnread = null;
    let pendingRefresh = null;
    let refreshQueued = false;
    let supportMessageIds = null;
    let toastTimer = null;
    let bellBadge = null;
    let reloadingForNewOrder = false;

    // Gắn nút hình cái chuông ngay bên trái "Khu vực quản trị" trên topbar
    const topActions = document.querySelector('.fit-admin-top-actions');
    if (topActions) {
        const bellBtn = document.createElement('button');
        bellBtn.type = 'button';
        bellBtn.className = 'ff-bell-btn';
        bellBtn.setAttribute('aria-label', 'Mở thông báo đơn hàng');
        bellBtn.innerHTML = `
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/>
                <path d="M13.73 21a2 2 0 0 1-3.46 0"/>
            </svg>
            <span class="ff-bell-badge" hidden></span>`;
        bellBadge = bellBtn.querySelector('.ff-bell-badge');
        bellBtn.addEventListener('click', () => {
            openDrawer();
            refresh();
        });
        topActions.prepend(bellBtn);
    }

    function openDrawer() {
        if (!drawer || !backdrop) return;
        drawer.classList.add('is-open');
        backdrop.classList.add('is-open');
        hideToast();
    }

    function closeDrawer() {
        if (!drawer || !backdrop) return;
        drawer.classList.remove('is-open');
        backdrop.classList.remove('is-open');
    }

    if (drawerClose) drawerClose.addEventListener('click', closeDrawer);
    if (backdrop) backdrop.addEventListener('click', closeDrawer);

    function updateBadge(el, count) {
        if (!el) return;
        const n = Number(count) || 0;
        el.textContent = n > 99 ? '99+' : String(n);
        el.hidden = n <= 0;
    }

    function hideToast() {
        if (!toast) return;
        clearTimeout(toastTimer);
        toast.classList.remove('is-open');
    }

    function showToast(text, href) {
        if (!toast || !toastLink) return;
        clearTimeout(toastTimer);
        toastLink.textContent = text;
        toastLink.href = href || ordersUrl || '#';
        toast.hidden = false;
        requestAnimationFrame(() => {
            requestAnimationFrame(() => toast.classList.add('is-open'));
        });
        toastTimer = setTimeout(hideToast, 5500);
    }

    if (toastClose) toastClose.addEventListener('click', hideToast);

    async function markAsRead(assignment) {
        const headers = {};
        if (csrfHeader && csrfToken) headers[csrfHeader] = csrfToken;
        const response = await fetch(`${endpoint}/${assignment.orderId}/read`, {
            method: 'POST',
            headers,
            body: new URLSearchParams({ assignedAt: assignment.assignedAt || '' }),
            redirect: 'error',
            keepalive: true
        });
        if (response.ok) {
            await pendingRefresh;
            return refresh();
        }
    }

    async function markSupportAsRead(ticketId) {
        const headers = {};
        if (csrfHeader && csrfToken) headers[csrfHeader] = csrfToken;
        await fetch(`${endpoint}/support/${ticketId}/read`, {
            method: 'POST',
            headers,
            redirect: 'error',
            keepalive: true
        });
    }

    function createNotifCard({ titleText, badgeText, previewText, timeIso, read, unreadLabel, targetUrl, onRead }) {
        const li = document.createElement('li');
        li.className = 'ff-notif-item' + (!read ? ' is-unread' : '');
        li.style.cursor = targetUrl ? 'pointer' : 'default';

        const titleRow = document.createElement('div');
        titleRow.style.display = 'flex';
        titleRow.style.alignItems = 'center';
        titleRow.style.justifyContent = 'space-between';
        titleRow.style.gap = '8px';

        const title = document.createElement('span');
        title.style.fontWeight = '700';
        title.style.fontSize = '13.5px';
        title.style.color = '#36261d';
        title.textContent = titleText;

        const codeBadge = document.createElement('span');
        codeBadge.style.fontSize = '12px';
        codeBadge.style.fontWeight = '700';
        codeBadge.style.color = '#a44234';
        codeBadge.style.background = '#fbf0ed';
        codeBadge.style.border = '1px solid #e6c6bf';
        codeBadge.style.padding = '2px 8px';
        codeBadge.style.borderRadius = '999px';
        codeBadge.style.flexShrink = '0';
        codeBadge.textContent = badgeText;

        titleRow.append(title, codeBadge);
        li.append(titleRow);

        if (previewText) {
            const preview = document.createElement('div');
            preview.style.fontSize = '12.5px';
            preview.style.color = '#5c463a';
            preview.style.whiteSpace = 'nowrap';
            preview.style.overflow = 'hidden';
            preview.style.textOverflow = 'ellipsis';
            preview.textContent = previewText;
            li.append(preview);
        }

        const meta = document.createElement('div');
        meta.className = 'ff-notif-meta';
        const dt = timeIso ? new Date(timeIso) : null;
        const timeEl = document.createElement('span');
        timeEl.textContent = dt && !Number.isNaN(dt.getTime()) ? dateFormat.format(dt) : '';
        meta.append(timeEl);

        if (!read) {
            const dot = document.createElement('span');
            dot.textContent = unreadLabel || 'Mới';
            dot.style.color = '#a44234';
            dot.style.fontWeight = '700';
            meta.append(dot);
        }
        li.append(meta);

        if (targetUrl) {
            li.addEventListener('click', () => {
                if (!read && onRead) {
                    onRead().catch(() => {});
                }
                window.location.href = targetUrl;
            });
        }
        return li;
    }

    function renderNotifications(assignments, supportMessages) {
        if (!notifList) return;
        notifList.replaceChildren();
        const items = [];
        for (const a of (assignments || [])) {
            const t = a.assignedAt ? new Date(a.assignedAt).getTime() : 0;
            items.push({
                kind: 'order',
                read: !!a.read,
                ts: Number.isNaN(t) ? 0 : t,
                data: a
            });
        }
        for (const s of (supportMessages || [])) {
            const t = s.sentAt ? new Date(s.sentAt).getTime() : 0;
            items.push({
                kind: 'support',
                read: !!s.read,
                ts: Number.isNaN(t) ? 0 : t,
                data: s
            });
        }
        items.sort((x, y) => {
            if (x.read !== y.read) return x.read ? 1 : -1;
            return y.ts - x.ts;
        });

        if (!items.length) {
            const empty = document.createElement('li');
            empty.className = 'ff-notif-empty';
            empty.textContent = isAdmin
                ? 'Chưa có thông báo đơn hàng hoặc hỗ trợ mới.'
                : 'Bạn chưa có thông báo mới.';
            notifList.append(empty);
            return;
        }

        for (const item of items) {
            if (item.kind === 'order') {
                const a = item.data;
                notifList.append(createNotifCard({
                    titleText: isAdmin ? 'Đơn hàng mới' : 'Đơn được phân công',
                    badgeText: `Mã đơn: #${a.orderId}`,
                    timeIso: a.assignedAt,
                    read: a.read,
                    targetUrl: ordersUrl ? `${ordersUrl}/${a.orderId}` : null,
                    onRead: () => markAsRead(a)
                }));
            } else {
                const s = item.data;
                notifList.append(createNotifCard({
                    titleText: `Hỗ trợ · ${s.customerName || 'Khách hàng'}`,
                    badgeText: `Hỗ trợ #${s.ticketId}`,
                    previewText: s.preview || 'Khách hàng vừa gửi tin nhắn mới',
                    timeIso: s.sentAt,
                    read: s.read,
                    targetUrl: supportUrl || null,
                    onRead: () => markSupportAsRead(s.ticketId)
                }));
            }
        }
    }

    async function load() {
        try {
            const response = await fetch(endpoint, {
                headers: { Accept: 'application/json' },
                redirect: 'error'
            });
            if (!response.ok) return;
            const next = await response.json();
            const unreadCount = Number(next.unreadCount) || 0;
            const unreadSupportCount = Number(next.unreadSupportCount) || 0;
            const nextSupportIds = new Map((next.supportMessages || []).map(s => [s.ticketId, Number(s.lastMessageId) || 0]));
            const newSupportMessage = supportMessageIds !== null && (next.supportMessages || []).some(s =>
                !s.read && (Number(s.lastMessageId) || 0) > (supportMessageIds.get(s.ticketId) || 0));
            const maxOrderId = (next.assignments || []).reduce((m, a) => Math.max(m, Number(a.orderId) || 0), 0);
            const hasNewOrder = (lastUnread !== null && unreadCount > lastUnread)
                || (lastMaxOrderId !== null && maxOrderId > lastMaxOrderId);
            updateBadge(ordersBadge, unreadCount);
            updateBadge(supportBadge, unreadSupportCount);
            updateBadge(bellBadge, unreadCount + unreadSupportCount);
            renderNotifications(next.assignments, next.supportMessages);

            if (hasNewOrder && isOrdersListPage && !reloadingForNewOrder) {
                reloadingForNewOrder = true;
                sessionStorage.setItem(SEEN_TOAST_KEY, String(unreadCount));
                window.location.reload();
                return;
            }

            if (unreadCount === 0) {
                sessionStorage.setItem(SEEN_TOAST_KEY, '0');
            } else {
                const seenRaw = sessionStorage.getItem(SEEN_TOAST_KEY);
                const seenCount = seenRaw === null ? 0 : parseInt(seenRaw, 10);
                if (unreadCount > seenCount || (lastUnread !== null && unreadCount > lastUnread)) {
                    const diff = lastUnread !== null && unreadCount > lastUnread ? unreadCount - lastUnread : unreadCount;
                    const msg = isAdmin
                        ? (diff === 1 ? 'Có 1 đơn hàng mới chưa xem →' : `Có ${diff} đơn hàng mới chưa xem →`)
                        : (diff === 1 ? 'Bạn có 1 đơn hàng mới được giao →' : `Bạn có ${diff} đơn hàng mới được giao →`);
                    showToast(msg, ordersUrl);
                    sessionStorage.setItem(SEEN_TOAST_KEY, String(unreadCount));
                }
            }
            if (unreadSupportCount === 0) {
                sessionStorage.setItem(SEEN_SUPPORT_TOAST_KEY, '0');
            } else {
                const seenSupRaw = sessionStorage.getItem(SEEN_SUPPORT_TOAST_KEY);
                const seenSupCount = seenSupRaw === null ? 0 : parseInt(seenSupRaw, 10);
                if (newSupportMessage || unreadSupportCount > seenSupCount || (lastSupportUnread !== null && unreadSupportCount > lastSupportUnread)) {
                    const msg = unreadSupportCount === 1
                        ? 'Có 1 tin nhắn hỗ trợ mới từ khách hàng →'
                        : `Có ${unreadSupportCount} hội thoại hỗ trợ chưa đọc →`;
                    showToast(msg, supportUrl);
                    sessionStorage.setItem(SEEN_SUPPORT_TOAST_KEY, String(unreadSupportCount));
                }
            }
            lastUnread = unreadCount;
            lastMaxOrderId = maxOrderId;
            lastSupportUnread = unreadSupportCount;
            supportMessageIds = nextSupportIds;
        } catch {
            // Bỏ qua lỗi mạng tạm thời
        }
    }

    function refresh() {
        if (pendingRefresh) {
            refreshQueued = true;
            return pendingRefresh;
        }
        pendingRefresh = (async () => {
            do {
                refreshQueued = false;
                await load();
            } while (refreshQueued);
        })().finally(() => { pendingRefresh = null; });
        return pendingRefresh;
    }
    window.fitfoodRefreshOrderNotifications = refresh;

    if (supportUrl && window.EventSource) {
        const events = new EventSource('/admin/support/api/events');
        events.addEventListener('connected', refresh);
        events.addEventListener('chat-update', refresh);
    }

    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) refresh();
    });
    setInterval(() => {
        if (!document.hidden) refresh();
    }, isOrdersListPage ? 3000 : 15000);
    refresh();
})();
