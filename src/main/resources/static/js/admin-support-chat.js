(function () {
    'use strict';

    const root = document.getElementById('supportAdminApp');
    if (!root) return;

    const base = root.dataset.apiBase;

    const csrf =
        document.querySelector('meta[name="_csrf"]')
        ?.content || '';

    const csrfHeader =
        document.querySelector('meta[name="_csrf_header"]')
        ?.content || 'X-CSRF-TOKEN';

    const el = id => document.getElementById(id);

    const list = el('supportConversationList');
    const messages = el('supportMessages');
    const search = el('supportSearch');
    const filter = el('supportFilter');
    const reply = el('supportReply');
    const send = el('supportSend');
    const close = el('supportClose');

    const editBar = el('supportEditBar');
    const editPreview = el('supportEditPreview');
    const cancelEditButton = el('supportCancelEdit');

    const overlay = el('supportRecallOverlay');
    const cancelRecallButton = el('supportRecallCancel');
    const confirmRecallButton = el('supportRecallConfirm');

    const normalPlaceholder = reply.placeholder;

    let editingMessage = null;
    let previousDraft = '';

    let recallMessage = null;
    let recallTicketId = null;
    let recallTrigger = null;

    let conversations = [];
    let activeId = null;
    let adminId = null;

    let busy = false;
    let page = 1;
    let listRequest = null;
    let refreshQueued = false;
    let searchTimer;
    let threadLoading = false;

    let lastSnapshot = '';
    let lastTicket = null;
    let visibleMessageIds = null;
    let activeMenu = null;

    // DONG MENU BA CHAM
    function closeMenu() {
        if (!activeMenu) return;

        activeMenu.panel.hidden = true;

        activeMenu.trigger.setAttribute(
            'aria-expanded',
            'false'
        );

        activeMenu.wrap.classList.remove('is-open');
        activeMenu = null;
    }

    function toggleMenu(wrap, trigger, panel) {
        const wasOpen =
            activeMenu && activeMenu.panel === panel;

        closeMenu();

        if (wasOpen) return;

        panel.hidden = false;

        trigger.setAttribute(
            'aria-expanded',
            'true'
        );

        wrap.classList.add('is-open');

        activeMenu = {wrap, trigger, panel};
    }

    // BAM RA NGOAI DE DONG MENU
    document.addEventListener('pointerdown', e => {
        if (
            activeMenu &&
            !activeMenu.wrap.contains(e.target)
        ) {
            closeMenu();
        }
    });

    document.addEventListener('keydown', e => {
        if (e.key === 'Escape' && activeMenu) {
            const trigger = activeMenu.trigger;
            closeMenu();
            trigger.focus();
        }
    });

    function error(message) {
        el('supportError').textContent = message || '';
    }

    function make(tag, cls, value) {
        const node = document.createElement(tag);

        if (cls) node.className = cls;

        if (value !== undefined) {
            node.textContent = value;
        }

        return node;
    }

    // API
    async function api(url, options = {}) {
        const response = await fetch(url, {
            credentials: 'same-origin',
            cache: 'no-store',
            ...options,
            headers: {
                Accept: 'application/json',
                ...(options.headers || {})
            }
        });

        const type =
            response.headers.get('content-type') || '';

        if (
            response.status === 401 ||
            response.status === 403 ||
            response.redirected
        ) {
            throw new Error(
                'Phiên đăng nhập hoặc quyền Admin không hợp lệ.'
            );
        }

        if (!response.ok) {
            if (response.status === 400) {
                throw new Error(
                    'Tin nhắn phải có từ 1 đến 1000 ký tự.'
                );
            }

            if (response.status === 404) {
                throw new Error(
                    'Tin nhắn hoặc cuộc chat không tồn tại, hoặc bạn không có quyền.'
                );
            }

            throw new Error(
                'Không kết nối được hệ thống chat. Vui lòng thử lại sau.'
            );
        }

        if (!type.includes('application/json')) {
            throw new Error(
                'Máy chủ không trả về JSON.'
            );
        }

        return response.json();
    }

    function post(url, body) {
        const headers = {
            'Content-Type': 'application/json'
        };

        headers[csrfHeader] = csrf;

        return api(url, {
            method: 'POST',
            headers,
            body: JSON.stringify(body)
        });
    }

    // CHINH SUA TRUC TIEP TAI O NHAP ADMIN
    function beginEdit(message) {
        if (busy || activeId == null) return;

        if (!editingMessage) {
            previousDraft = reply.value;
        }

        editingMessage = message;

        editPreview.textContent =
            message.content || '';

        editBar.hidden = false;

        reply.value = message.content || '';
        reply.placeholder = 'Chỉnh sửa tin nhắn...';

        send.textContent = 'Lưu';

        error('');
        reply.focus();

        reply.setSelectionRange(
            reply.value.length,
            reply.value.length
        );
    }

    function cancelEdit(restoreDraft = true) {
        editingMessage = null;
        editBar.hidden = true;
        editPreview.textContent = '';

        reply.placeholder = normalPlaceholder;
        send.textContent = 'Gửi';

        reply.value = restoreDraft
            ? previousDraft
            : '';

        previousDraft = '';
    }

    cancelEditButton.addEventListener('click', () => {
        cancelEdit();
        reply.focus();
    });

    // MO BANG XAC NHAN THU HOI
    function openRecall(message, trigger) {
        if (busy || activeId == null) return;

        recallMessage = message;
        recallTicketId = activeId;
        recallTrigger = trigger;

        overlay.hidden = false;
        cancelRecallButton.focus();
    }

    function closeRecall() {
        if (busy) return;

        overlay.hidden = true;

        recallMessage = null;
        recallTicketId = null;

        if (
            recallTrigger &&
            recallTrigger.isConnected
        ) {
            recallTrigger.focus();
        }

        recallTrigger = null;
    }

    cancelRecallButton.addEventListener(
        'click',
        closeRecall
    );

    overlay.addEventListener('click', e => {
        if (e.target === overlay) {
            closeRecall();
        }
    });

    // ESC VA TAB TRONG BANG XAC NHAN
    overlay.addEventListener('keydown', e => {
        if (e.key === 'Escape') {
            e.preventDefault();
            closeRecall();
        }

        if (e.key !== 'Tab') return;

        if (
            e.shiftKey &&
            document.activeElement === cancelRecallButton
        ) {
            e.preventDefault();
            confirmRecallButton.focus();

        } else if (
            !e.shiftKey &&
            document.activeElement === confirmRecallButton
        ) {
            e.preventDefault();
            cancelRecallButton.focus();
        }
    });

    // XAC NHAN THU HOI
    confirmRecallButton.addEventListener('click', async () => {
        if (
            busy ||
            !recallMessage ||
            recallTicketId == null
        ) {
            return;
        }

        busy = true;

        confirmRecallButton.disabled = true;
        cancelRecallButton.disabled = true;

        const message = recallMessage;
        const ticketId = recallTicketId;

        try {
            const data = await post(
                base +
                '/' + encodeURIComponent(ticketId) +
                '/messages/' +
                encodeURIComponent(message.id) +
                '/recall',
                {}
            );

            overlay.hidden = true;

            recallMessage = null;
            recallTicketId = null;
            recallTrigger = null;

            if (
                editingMessage &&
                editingMessage.id === message.id
            ) {
                cancelEdit();
            }

            if (ticketId === activeId) {
                lastSnapshot = '';
                renderThread(data);
            }

            await loadList(true);
            error('');

        } catch (e) {
            error(
                e.message ||
                'Không thể thu hồi tin nhắn.'
            );

            overlay.hidden = true;
            recallMessage = null;
            recallTicketId = null;
            recallTrigger = null;

        } finally {
            busy = false;
            confirmRecallButton.disabled = false;
            cancelRecallButton.disabled = false;
        }
    });

    function statusClass(status) {
        return status === 'Đã xử lý'
            ? ' is-closed'
            : status === 'Đang xử lý'
                ? ' is-active'
                : '';
    }

    // HIEN THI DANH SACH HOI THOAI
    function renderList() {
        const rows = conversations;
        const scroll = list.scrollTop;
        list.replaceChildren();

        if (!rows.length) {
            list.append(
                make(
                    'div',
                    'sc-empty',
                    'Chưa có hội thoại phù hợp.'
                )
            );
        }

        rows.forEach(c => {
            const button = make(
                'button',
                'sc-customer' +
                (c.id === activeId ? ' is-active' : '')
            );

            button.type = 'button';

            const line = make(
                'div',
                'sc-customer-line'
            );

            line.append(
                make(
                    'strong',
                    '',
                    c.customerName || 'Khách #' + c.id
                )
            );

            const badges = make('span', 'sc-customer-badges');
            if (c.unreadCount > 0) {
                const unread = make('span', 'sc-unread-count', String(c.unreadCount));
                unread.setAttribute('aria-label', c.unreadCount + ' tin nhắn chưa đọc');
                badges.append(unread);
            }
            badges.append(
                make(
                    'span',
                    'sc-status' + statusClass(c.status),
                    c.status || ''
                )
            );
            line.append(badges);

            button.append(line);

            button.append(
                make(
                    'small',
                    '',
                    c.customerEmail || ''
                )
            );

            button.append(
                make(
                    'div',
                    'sc-preview',
                    c.preview || 'Chưa có tin nhắn'
                )
            );

            button.append(
                make(
                    'small',
                    '',
                    c.lastAt || ''
                )
            );

            button.addEventListener('click', () => {
                if (busy) return;

                closeMenu();

                if (editingMessage) {
                    cancelEdit(false);
                }

                closeRecall();

                activeId = c.id;
                lastSnapshot = '';

                renderList();
                loadThread();
            });

            list.append(button);
        });

        list.scrollTop = scroll;
    }

    // TAI DANH SACH HOI THOAI
    async function loadList(silent = false, requestedPage = page) {
        if (listRequest && silent) {
            refreshQueued = true;
            return;
        }
        listRequest?.abort();
        const request = new AbortController();
        listRequest = request;
        const params = new URLSearchParams({
            page: requestedPage, keyword: search.value.trim(), status: filter.value
        });

        try {
            const result = await api(base + '?' + params, {signal: request.signal});
            if (request.signal.aborted) return;
            if (!silent || page !== result.page) list.scrollTop = 0;
            page = result.page;
            conversations = result.items;
            const offset = (page - 1) * result.pageSize;
            const range = result.total ? (offset + 1) + '–' + (offset + conversations.length) + ' / ' : '';
            el('supportCount').textContent = range + result.total + ' cuộc chat';
            window.renderAdminPagination(el('supportPages'), page, result.total, result.pageSize,
                next => loadList(false, next));
            renderList();

            if (!silent) error('');

        } catch (e) {
            if (!silent && !request.signal.aborted) {
                error(e.message);
            }

        } finally {
            if (listRequest === request) {
                listRequest = null;
                if (refreshQueued) {
                    refreshQueued = false;
                    loadList(true);
                }
            }
        }
    }

    // HIEN THI NOI DUNG HOI THOAI
    function renderThread(data) {
        const c = data.conversation;

        if (lastTicket !== c.id) {
            messages.dataset.loaded = '';
            lastTicket = c.id;
            lastSnapshot = '';
            visibleMessageIds = null;
        }

        el('supportCustomerName').textContent =
            c.customerName || 'Khách #' + c.id;

        el('supportCustomerEmail').textContent =
            (c.customerEmail || '') +
            ' · ' +
            (c.status || '');

        const closed = c.status === 'Đã xử lý';
        close.disabled = closed;
        reply.disabled = closed;
        if (closed) reply.value = '';
        reply.placeholder = closed ? 'Ticket đã đóng' : 'Nhập phản hồi cho khách hàng...';
        send.disabled = closed;

        const rows = Array.isArray(data.messages)
            ? data.messages
            : [];

        const next = JSON.stringify(rows);

        if (next === lastSnapshot) return;

        lastSnapshot = next;

        // Kiem tra tin nhan dang sua con hop le
        if (editingMessage) {
            const latest = rows.find(
                m => m.id === editingMessage.id
            );

            if (latest && latest.recalled) {
                cancelEdit();

                error(
                    'Tin nhắn đang sửa đã được thu hồi.'
                );
            }
        }

        closeMenu();

        const nearBottom =
            messages.scrollHeight -
            messages.scrollTop -
            messages.clientHeight < 90;

        messages.replaceChildren();

        if (!rows.length) {
            messages.append(
                make(
                    'div',
                    'sc-empty',
                    'Chưa có tin nhắn.'
                )
            );
        }

        rows.forEach((m, index) => {
            const own = m.sender === 'ADMIN';
            const recalled = !!m.recalled;
            const nextMessage = rows[index + 1];
            const gap = nextMessage && m.sentAtMillis != null && nextMessage.sentAtMillis != null
                ? nextMessage.sentAtMillis - m.sentAtMillis : null;
            const showDetails = !nextMessage || nextMessage.sender !== m.sender
                || gap === null || gap < 0 || gap >= 20 * 60 * 1000;
            const previousMessage = rows[index - 1];
            const previousGap = previousMessage && previousMessage.sentAtMillis != null && m.sentAtMillis != null
                ? m.sentAtMillis - previousMessage.sentAtMillis : null;
            const showSender = !previousMessage || previousMessage.sender !== m.sender
                || previousGap === null || previousGap < 0 || previousGap >= 20 * 60 * 1000;

            const row = make(
                'div',
                'sc-msg' +
                (own ? ' from-admin' : '') +
                (showSender ? ' is-group-start' : ' is-continuation')
            );

            if (visibleMessageIds && !visibleMessageIds.has(m.id)) {
                row.classList.add('is-new');
            }

            if (showSender) row.append(
                make(
                    'small',
                    '',
                    own
                        ? 'Quản trị viên FITFOOD'
                        : (c.customerName || 'Khách hàng')
                )
            );

            // BUBBLE VA DAU BA CHAM CUNG HANG
            const messageLine = make(
                'div',
                'sc-message-line'
            );

            messageLine.append(
                make(
                    'div',
                    'sc-bubble' +
                    (recalled ? ' is-recalled' : ''),
                    recalled
                        ? 'Tin nhắn đã được thu hồi'
                        : (m.content || '')
                )
            );

            // CHI ADMIN DA GUI TIN MOI CO BA CHAM
            if (
                own &&
                m.canManage &&
                !recalled &&
                Number(m.senderId) === Number(adminId)
            ) {
                const wrap = make(
                    'div',
                    'sc-message-menu-wrap'
                );

                const trigger = make(
                    'button',
                    'sc-menu-trigger',
                    '⋮'
                );

                trigger.type = 'button';

                trigger.setAttribute(
                    'aria-label',
                    'Tùy chọn tin nhắn'
                );

                trigger.setAttribute(
                    'aria-haspopup',
                    'menu'
                );

                trigger.setAttribute(
                    'aria-expanded',
                    'false'
                );

                const menu = make(
                    'div',
                    'sc-menu-dropdown'
                );

                menu.hidden = true;
                menu.setAttribute('role', 'menu');

                const edit = make(
                    'button',
                    '',
                    'Chỉnh sửa'
                );

                const recall = make(
                    'button',
                    'is-danger',
                    'Thu hồi'
                );

                edit.type = 'button';
                recall.type = 'button';

                edit.setAttribute('role', 'menuitem');
                recall.setAttribute('role', 'menuitem');

                trigger.addEventListener('click', e => {
                    e.stopPropagation();

                    toggleMenu(
                        wrap,
                        trigger,
                        menu
                    );
                });

                // DUA TIN NHAN VAO O NHAP
                edit.addEventListener('click', () => {
                    closeMenu();
                    beginEdit(m);
                });

                // MO MODAL XAC NHAN THU HOI
                recall.addEventListener('click', () => {
                    closeMenu();
                    openRecall(m, trigger);
                });

                menu.append(edit, recall);
                wrap.append(trigger, menu);
                messageLine.append(wrap);
            }

            row.append(messageLine);

            if (showDetails) row.append(
                make(
                    'small',
                    '',
                    (m.sentAt || '') +
                    (
                        m.edited && !recalled
                            ? ' · Đã chỉnh sửa'
                            : ''
                    ) + (own && !recalled ? ' · ' + ({SENT: 'Đã gửi', DELIVERED: 'Đã nhận', SEEN: 'Đã xem'}[m.deliveryStatus] || 'Đã gửi') : '')
                )
            );

            messages.append(row);
        });

        visibleMessageIds = new Set(rows.map(m => m.id));

        if (
            nearBottom ||
            !messages.dataset.loaded
        ) {
            messages.scrollTop = messages.scrollHeight;
        }

        messages.dataset.loaded = 'true';
    }

    // TAI TIN NHAN
    async function loadThread(silent = false) {
        if (
            threadLoading ||
            busy ||
            !overlay.hidden ||
            activeId == null
        ) {
            return;
        }

        threadLoading = true;

        const requestedId = activeId;

        try {
            const data = await api(
                base +
                '/' +
                encodeURIComponent(requestedId)
            );

            if (requestedId === activeId) {
                renderThread(data);
                const visible = !document.hidden && document.hasFocus()
                    && messages.scrollHeight - messages.scrollTop - messages.clientHeight < 90;
                const incoming = (data.messages || []).filter(m => m.sender === 'USER' && (visible ? m.deliveryStatus !== 'SEEN' : m.deliveryStatus === 'SENT'));
                if (incoming.length) {
                    await post(base + '/' + encodeURIComponent(requestedId) + '/receipts', {
                        throughId: Math.max(...incoming.map(m => m.id)), seen: visible
                    });
                    if (visible) await loadList(true);
                }
            }

            if (!silent) error('');

        } catch (e) {
            if (!silent) error(e.message);

        } finally {
            threadLoading = false;

            if (
                requestedId !== activeId &&
                activeId != null
            ) {
                loadThread(false);
            }
        }
    }

    // GUI TIN NHAN HOAC LUU CHINH SUA ADMIN
    el('supportReplyForm').addEventListener(
        'submit',
        async e => {
            e.preventDefault();

            if (busy || activeId == null) return;

            const content = reply.value.trim();

            if (!content || content.length > 1000) {
                error(
                    'Tin nhắn phải có từ 1 đến 1000 ký tự.'
                );
                return;
            }

            busy = true;
            send.disabled = true;

            try {
                const requestedId = activeId;

                const editedId = editingMessage
                    ? editingMessage.id
                    : null;

                // Co ID dang sua -> API edit
                // Khong co -> API reply
                const url = editedId !== null
                    ? base +
                      '/' + encodeURIComponent(requestedId) +
                      '/messages/' +
                      encodeURIComponent(editedId) +
                      '/edit'
                    : base +
                      '/' + encodeURIComponent(requestedId) +
                      '/reply';

                const data = await post(url, {content});

                if (editedId !== null) {
                    cancelEdit();
                } else {
                    reply.value = '';
                }

                if (requestedId === activeId) {
                    lastSnapshot = '';
                    renderThread(data);
                }

                await loadList(true);
                error('');

            } catch (err) {
                error(err.message);

            } finally {
                busy = false;
                send.disabled = false;
                reply.focus();
            }
        }
    );

    const closeDialog = el('supportCloseDialog');
    const closeCancel = el('supportCloseCancel');
    const closeConfirm = el('supportCloseConfirm');
    const closeText = el('supportCloseConfirmText');
    const closeSpinner = closeConfirm.querySelector('.sc-close-spinner');
    const closeError = el('supportCloseError');
    let closeTicketId = null;

    close.addEventListener('click', () => {
        if (busy || activeId == null) return;
        closeTicketId = activeId;
        closeError.hidden = true;
        closeDialog.showModal();
        closeCancel.focus();
    });

    closeCancel.addEventListener('click', () => closeDialog.close());
    closeDialog.addEventListener('cancel', e => {
        if (busy) e.preventDefault();
    });

    closeConfirm.addEventListener('click', async () => {
        if (busy || closeTicketId == null) return;

        busy = true;
        close.disabled = true;
        closeCancel.disabled = true;
        closeConfirm.disabled = true;
        closeSpinner.hidden = false;
        closeText.textContent = 'Đang đóng...';
        closeError.hidden = true;

        try {
            const requestedId = closeTicketId;

            const data = await post(
                base +
                '/' + encodeURIComponent(requestedId) +
                '/close',
                {}
            );

            if (requestedId === activeId) {
                renderThread(data);
            }

            await loadList(true);
            error('');
            closeDialog.close();

        } catch (err) {
            closeError.textContent = err.message || 'Không thể đóng cuộc trò chuyện. Vui lòng thử lại.';
            closeError.hidden = false;
            close.disabled = false;

        } finally {
            busy = false;
            closeCancel.disabled = false;
            closeConfirm.disabled = false;
            closeSpinner.hidden = true;
            closeText.textContent = 'Đóng chat';
        }
    });

    search.addEventListener('input', () => {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(() => loadList(false, 1), 250);
    });
    filter.addEventListener('change', () => {
        clearTimeout(searchTimer);
        loadList(false, 1);
    });

    reply.addEventListener('keydown', e => {
        if (
            e.key === 'Enter' &&
            !e.shiftKey &&
            !e.isComposing
        ) {
            e.preventDefault();

            el('supportReplyForm').requestSubmit();
        }
    });

    // LAY ID ADMIN DANG DANG NHAP
    api(
        base.replace(/\/conversations$/, '/me')
    )
    .then(me => {
        adminId = me.id;
        loadList();
    })
    .catch(e => error(e.message));

    if (window.EventSource) {
        const events = new EventSource('/admin/support/api/events');
        const refreshChat = () => {
            loadList(true);
            loadThread(true);
        };
        events.addEventListener('connected', refreshChat);
        events.addEventListener('chat-update', () => {
            refreshChat();
            setTimeout(refreshChat, 500);
        });
    }

    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) {
            loadList(true);
            loadThread(true);
        }
    });
    window.addEventListener('focus', () => loadThread(true));
    messages.addEventListener('scroll', () => {
        if (messages.scrollHeight - messages.scrollTop - messages.clientHeight < 90) loadThread(true);
    });

    // DU PHONG KHI KET NOI SU KIEN BI GIAN DOAN
    setInterval(() => {
        if (!document.hidden && !busy) {
            loadList(true);
            loadThread(true);
        }
    }, 8000);

})();
