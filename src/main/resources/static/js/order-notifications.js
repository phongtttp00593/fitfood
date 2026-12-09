(() => {
    const widget = document.querySelector('.ff-order-notifications');
    if (!widget) return;

    const toggle = widget.querySelector('.ff-notification-toggle');
    const badge = widget.querySelector('.ff-notification-badge');
    const dialog = widget.querySelector('.ff-notification-dialog');
    const list = widget.querySelector('.ff-notification-list');
    const message = widget.querySelector('.ff-notification-message');
    const toast = widget.querySelector('.ff-notification-toast');
    const { endpoint, ordersUrl, csrfHeader, csrfToken, role } = widget.dataset;
    const isAdmin = role === 'admin';
    const dateFormat = new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short' });
    let feed;
    let pendingRefresh;
    let toastTimeout;

    function showToast(count) {
        clearTimeout(toastTimeout);
        toast.hidden = false;
        toast.textContent = isAdmin
            ? (count === 1 ? 'Có một đơn hàng mới.' : `Có thêm ${count} đơn hàng mới.`)
            : (count === 1
                ? 'Bạn vừa được phân công một đơn hàng.'
                : `Bạn vừa được phân công thêm ${count} đơn hàng.`);
        toastTimeout = setTimeout(() => {
            toast.hidden = true;
            toast.textContent = '';
        }, 6000);
    }

    async function markAsRead(assignment) {
        const response = await fetch(`${endpoint}/${assignment.orderId}/read`, {
            method: 'POST',
            headers: { [csrfHeader]: csrfToken },
            body: new URLSearchParams({ assignedAt: assignment.assignedAt }),
            redirect: 'error',
            keepalive: true
        });
        if (!response.ok) throw new Error('Cannot mark assignment as read');

        // A poll that started before the write may still contain the old read state.
        await pendingRefresh;
        return refresh();
    }

    function renderAssignments(assignments) {
        message.hidden = assignments.length > 0;
        message.textContent = isAdmin
            ? 'Chưa có thông báo đơn hàng mới.'
            : 'Bạn chưa có thông báo phân công đơn hàng.';
        list.replaceChildren();

        for (const assignment of assignments) {
            const row = document.createElement('li');
            row.className = 'ff-notification-item';
            row.classList.toggle('ff-notification-unread', !assignment.read);

            const label = document.createElement(ordersUrl ? 'a' : 'span');
            label.textContent = isAdmin
                ? `Đơn hàng mới #${assignment.orderId}`
                : `Bạn được phân công đơn #${assignment.orderId}`;
            if (ordersUrl) {
                label.href = `${ordersUrl}/${assignment.orderId}`;
                if (!assignment.read) {
                    label.addEventListener('click', () => {
                        markAsRead(assignment).catch(showReadError);
                    });
                }
            }
            row.append(label);

            const time = document.createElement('time');
            time.dateTime = assignment.assignedAt + 'Z';
            const assignedAt = new Date(time.dateTime);
            time.textContent = Number.isNaN(assignedAt.getTime()) ? '' : dateFormat.format(assignedAt);
            row.append(time);

            if (!assignment.read) {
                const mark = document.createElement('button');
                mark.type = 'button';
                mark.textContent = 'Đánh dấu đã đọc';
                mark.setAttribute('aria-label', `Đánh dấu thông báo đơn #${assignment.orderId} đã đọc`);
                mark.addEventListener('click', async () => {
                    mark.disabled = true;
                    try {
                        await markAsRead(assignment);
                    } catch {
                        showReadError();
                    } finally {
                        mark.disabled = false;
                    }
                });
                row.append(mark);
            }
            list.append(row);
        }
    }

    function showReadError() {
        message.hidden = false;
        message.textContent = 'Không thể đánh dấu đã đọc. Vui lòng thử lại.';
    }

    async function load() {
        try {
            const response = await fetch(endpoint, {
                headers: { Accept: 'application/json' },
                redirect: 'error'
            });
            if (!response.ok) throw new Error('Cannot load order notifications');
            const next = await response.json();
            const unreadCount = next.unreadCount;
            if (feed && unreadCount > feed.unreadCount) {
                showToast(unreadCount - feed.unreadCount);
            }
            badge.textContent = unreadCount > 99 ? '99+' : String(unreadCount);
            badge.hidden = unreadCount === 0;
            toggle.setAttribute('aria-label', unreadCount
                ? `Thông báo đơn hàng, ${unreadCount} chưa đọc` : 'Thông báo đơn hàng');

            if (!feed || JSON.stringify(feed.assignments) !== JSON.stringify(next.assignments)) {
                renderAssignments(next.assignments);
            }
            feed = next;
        } catch {
            if (!feed) {
                message.hidden = false;
                message.textContent = 'Không thể tải thông báo. Vui lòng thử lại.';
            }
        }
    }

    function refresh() {
        if (!pendingRefresh) {
            pendingRefresh = load().finally(() => { pendingRefresh = null; });
        }
        return pendingRefresh;
    }

    toggle.addEventListener('click', () => {
        dialog.showModal();
        refresh();
    });
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) refresh();
    });
    setInterval(() => {
        if (!document.hidden) refresh();
    }, 15000);
    refresh();
})();
