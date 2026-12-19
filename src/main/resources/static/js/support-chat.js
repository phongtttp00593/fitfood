
/*
 * FITFOOD - CHAT USER
 * - Ba cham ben canh tin nhan
 * - Chinh sua truc tiep trong o chat
 * - Bang xac nhan thu hoi theo giao dien FITFOOD
 */
(function () {
    'use strict';

    document.querySelectorAll('[data-support-chat]').forEach(initChat);
    document.querySelectorAll('.ff-chat-guest').forEach(button => {
        makeSupportDraggable(button);
        button.addEventListener('click', event => {
            if (event.defaultPrevented) return;
            event.preventDefault();
            button.blur();
            showGuestLoginNotice();
        });
    });

    function showGuestLoginNotice() {
        let toast = document.getElementById('ffChatGuestNotice');
        if (!toast) {
            toast = document.createElement('div');
            toast.id = 'ffChatGuestNotice';
            toast.className = 'ff-chat-guest-notice';
            toast.setAttribute('role', 'status');
            document.body.appendChild(toast);
        }
        const onLoginPage = window.location.pathname === '/dang-nhap';
        toast.innerHTML = '<span>Hãy đăng nhập để được nhắn tin hỗ trợ.</span>'
            + (onLoginPage ? '' : '<a href="/dang-nhap" style="color:#9b2c1f;font-weight:700;white-space:nowrap;text-decoration:underline;">Đăng nhập</a>');
        toast.classList.remove('is-visible');
        void toast.offsetWidth;
        toast.classList.add('is-visible');
        clearTimeout(toast._hideTimer);
        toast._hideTimer = setTimeout(() => {
            toast.classList.remove('is-visible');
        }, 3500);
    }

    function keepInBounds(value, min, max) {
        return Math.max(min, Math.min(value, max));
    }

    function makeSupportDraggable(button, panel) {
        const viewport = window.visualViewport;
        let gesture = null;
        let dragged = false;
        let moved = false;

        button.classList.add('ff-chat-draggable');

        function visibleBounds() {
            const margin = 8;
            const left = viewport?.offsetLeft ?? 0;
            const top = viewport?.offsetTop ?? 0;
            return {
                left: left + margin,
                top: top + margin,
                right: left + (viewport?.width ?? window.innerWidth) - margin,
                bottom: top + (viewport?.height ?? window.innerHeight) - margin
            };
        }

        function placePanel() {
            if (!moved || !panel || panel.hidden) return;

            const bounds = visibleBounds();
            const anchor = button.getBoundingClientRect();
            const gap = 8;
            const above = anchor.top - bounds.top - gap;
            const below = bounds.bottom - anchor.bottom - gap;
            panel.style.maxWidth = `${bounds.right - bounds.left}px`;
            panel.style.maxHeight = `${Math.min(Math.max(above, below, 260), bounds.bottom - bounds.top)}px`;

            const width = panel.offsetWidth;
            const height = panel.offsetHeight;
            const left = keepInBounds(anchor.right - width, bounds.left, bounds.right - width);
            const preferredTop = above >= below ? anchor.top - height - gap : anchor.bottom + gap;
            const top = keepInBounds(preferredTop, bounds.top, bounds.bottom - height);
            panel.style.inset = `${top}px auto auto ${left}px`;
        }

        function moveButton(left, top) {
            const bounds = visibleBounds();
            const x = keepInBounds(left, bounds.left, bounds.right - button.offsetWidth);
            const y = keepInBounds(top, bounds.top, bounds.bottom - button.offsetHeight);
            button.style.inset = `${y}px auto auto ${x}px`;
            placePanel();
        }

        function keepVisible() {
            if (!moved) return;
            const rect = button.getBoundingClientRect();
            moveButton(rect.left, rect.top);
        }

        button.addEventListener('pointerdown', event => {
            if (!event.isPrimary || event.button !== 0) return;

            const rect = button.getBoundingClientRect();
            gesture = {
                id: event.pointerId,
                type: event.pointerType,
                x: event.clientX,
                y: event.clientY,
                left: rect.left,
                top: rect.top
            };
            dragged = false;
            button.setPointerCapture(event.pointerId);
        });

        button.addEventListener('pointermove', event => {
            if (gesture?.id !== event.pointerId) return;

            const dx = event.clientX - gesture.x;
            const dy = event.clientY - gesture.y;
            if (!dragged && Math.hypot(dx, dy) < 6) return;

            dragged = true;
            moved = true;
            button.classList.add('is-dragging');
            moveButton(gesture.left + dx, gesture.top + dy);
        });

        function endGesture(event) {
            if (gesture?.id !== event.pointerId) return;
            gesture = null;
            button.classList.remove('is-dragging');
        }

        button.addEventListener('pointerup', endGesture);
        button.addEventListener('pointercancel', endGesture);
        button.addEventListener('lostpointercapture', endGesture);
        button.addEventListener('dragstart', event => event.preventDefault());
        button.addEventListener('contextmenu', event => {
            if (gesture?.type === 'touch') event.preventDefault();
        });
        button.addEventListener('click', event => {
            if (!dragged || event.detail === 0) return;
            event.preventDefault();
            event.stopImmediatePropagation();
        }, true);

        window.addEventListener('resize', keepVisible);
        viewport?.addEventListener('resize', keepVisible);
        viewport?.addEventListener('scroll', keepVisible);

        return placePanel;
    }

    function initChat(root) {
        const isWidget = root.dataset.mode === 'widget';

        const panel = isWidget
            ? root.querySelector('.ff-chat-panel')
            : root;

        const toggle = root.querySelector('[data-chat-toggle]');
        const closeButton = root.querySelector('[data-chat-close]');
        const form = root.querySelector('[data-chat-form]');
        const input = root.querySelector('[data-chat-input]');
        const send = root.querySelector('[data-chat-send]');
        const list = root.querySelector('[data-chat-messages]');
        const status = root.querySelector('[data-chat-status]');
        const error = root.querySelector('[data-chat-error]');

        if (!panel || !form || !input || !send || !list) return;

        let busy = false;
        let loading = false;
        let poller = null;
        let eventSource = null;
        let snapshot = '';
        let visibleMessageIds = null;
        let activeMenu = null;
        let editingMessage = null;
        let previousDraft = '';

        const normalPlaceholder = input.placeholder;

        // CSS giao dien User mau xanh FITFOOD
        if (!document.getElementById('ff-chat-edit-ui-css')) {
            const style = document.createElement('style');
            style.id = 'ff-chat-edit-ui-css';

            style.textContent = `
                .ff-chat-message-line {
                    display:flex;
                    align-items:center;
                    gap:5px;
                    max-width:100%;
                    min-width:0;
                }
                .ff-chat-message.is-own .ff-chat-message-line {
                    flex-direction:row-reverse;
                }
                .ff-chat-message-line .ff-chat-bubble {
                    min-width:0;
                    overflow-wrap:anywhere;
                }
                .ff-chat-menu-wrap {
                    position:relative;
                    display:inline-flex;
                    flex:0 0 28px;
                    z-index:1;
                }
                .ff-chat-menu-wrap.is-open { z-index:30; }
                .ff-chat-menu-trigger {
                    display:grid;
                    place-items:center;
                    width:28px;
                    height:28px;
                    border:0;
                    border-radius:50%;
                    background:transparent;
                    color:#6e5d4f;
                    font-size:23px;
                    cursor:pointer;
                }
                .ff-chat-menu-trigger:hover,
                .ff-chat-menu-trigger[aria-expanded="true"] {
                    background:#f8eee2;
                    color:#7a2016;
                }
                .ff-chat-menu-dropdown {
                    position:absolute;
                    right:0;
                    bottom:calc(100% + 5px);
                    min-width:150px;
                    padding:5px;
                    background:#fff;
                    border:1px solid #e6d8bc;
                    border-radius:11px;
                    box-shadow:0 10px 25px #7a201630;
                    z-index:31;
                    animation:ff-chat-appear .16s ease-out;
                }
                .ff-chat-menu-dropdown[hidden] {
                    display:none!important;
                }
                .ff-chat-menu-dropdown button {
                    display:block;
                    width:100%;
                    padding:10px;
                    text-align:left;
                    border:0;
                    border-radius:7px;
                    background:transparent;
                    color:#2b1e16;
                    font:inherit;
                    font-size:13px;
                    cursor:pointer;
                }
                .ff-chat-menu-dropdown button:hover {
                    background:#fbf3e6;
                }
                .ff-chat-menu-dropdown button.is-danger {
                    color:#b42318;
                }
                .ff-chat-menu-dropdown button.is-danger:hover {
                    background:#fff1ef;
                }

                /* THANH CHINH SUA PHIA TREN O CHAT */
                .ff-chat-edit-bar {
                    display:flex;
                    align-items:center;
                    justify-content:space-between;
                    gap:10px;
                    padding:10px 13px;
                    border-top:1px solid #e6d8bc;
                    border-left:3px solid #9b2c1f;
                    background:#fbf3e6;
                    color:#2b1e16;
                }
                .ff-chat-edit-bar[hidden] {
                    display:none!important;
                }
                .ff-chat-edit-label {
                    font-weight:700;
                    font-size:12px;
                    margin-bottom:3px;
                }
                .ff-chat-edit-text {
                    font-size:12px;
                    white-space:nowrap;
                    overflow:hidden;
                    text-overflow:ellipsis;
                    max-width:270px;
                    opacity:.85;
                }
                .ff-chat-edit-cancel {
                    flex:none;
                    border:1px solid #e6d8bc;
                    background:#fff;
                    color:#7a2016;
                    border-radius:8px;
                    padding:7px 10px;
                    cursor:pointer;
                    font:inherit;
                    font-size:12px;
                }

                /* MODAL XAC NHAN THU HOI */
                .ff-chat-recall-overlay {
                    position:fixed;
                    inset:0;
                    z-index:5000;
                    background:#0b251ab0;
                    display:flex;
                    align-items:center;
                    justify-content:center;
                    padding:20px;
                }
                .ff-chat-recall-overlay[hidden] {
                    display:none!important;
                }
                .ff-chat-recall-dialog {
                    width:min(390px,100%);
                    background:#fff;
                    border:1px solid #e6d8bc;
                    border-radius:18px;
                    padding:24px;
                    box-shadow:0 22px 65px #09201560;
                    color:#2b1e16;
                    font-family:inherit;
                }
                .ff-chat-recall-icon {
                    width:48px;
                    height:48px;
                    border-radius:50%;
                    background:#fff0ed;
                    color:#bd392a;
                    display:grid;
                    place-items:center;
                    font-size:25px;
                    margin-bottom:12px;
                }
                .ff-chat-recall-dialog h3 {
                    font-size:19px;
                    margin:0 0 8px;
                    color:#2b1e16;
                }
                .ff-chat-recall-dialog p {
                    font-size:14px;
                    line-height:1.6;
                    color:#6e5d4f;
                    margin:0 0 20px;
                }
                .ff-chat-recall-actions {
                    display:flex;
                    justify-content:flex-end;
                    gap:10px;
                }
                .ff-chat-recall-actions button {
                    padding:10px 16px;
                    border-radius:9px;
                    font:inherit;
                    font-weight:600;
                    cursor:pointer;
                }
                .ff-chat-recall-cancel {
                    border:1px solid #e6d8bc;
                    background:#fff;
                    color:#7a2016;
                }
                .ff-chat-recall-ok {
                    border:1px solid #b42318;
                    background:#b42318;
                    color:#fff;
                }
                .ff-chat-recall-actions button:disabled {
                    opacity:.55;
                    cursor:wait;
                }
                .ff-chat-menu-trigger:focus-visible,
                .ff-chat-menu-dropdown button:focus-visible,
                .ff-chat-edit-cancel:focus-visible,
                .ff-chat-recall-actions button:focus-visible {
                    outline:2px solid #9b2c1f;
                    outline-offset:2px;
                }
            `;

            document.head.append(style);
        }

        function make(tag, className, text) {
            const node = document.createElement(tag);

            if (className) {
                node.className = className;
            }

            if (text !== undefined) {
                node.textContent = text;
            }

            return node;
        }

        function setError(message) {
            if (!error) return;
            error.textContent = message || '';
            error.hidden = !message;
        }

        // THANH HIEN THI TIN NHAN DANG CHINH SUA
        const editBar = make('div', 'ff-chat-edit-bar');
        editBar.hidden = true;

        const editInfo = make('div', '');
        const editTitle = make(
            'div',
            'ff-chat-edit-label',
            '✎ Đang chỉnh sửa tin nhắn'
        );

        const editPreview = make(
            'div',
            'ff-chat-edit-text'
        );

        const cancelEditButton = make(
            'button',
            'ff-chat-edit-cancel',
            'Hủy'
        );

        cancelEditButton.type = 'button';

        editInfo.append(editTitle, editPreview);
        editBar.append(editInfo, cancelEditButton);

        // Chen thanh chinh sua ngay tren form chat
        form.parentNode.insertBefore(editBar, form);

        // TAO BANG XAC NHAN THU HOI
        const overlay = make(
            'div',
            'ff-chat-recall-overlay'
        );
        overlay.hidden = true;

        const dialog = make(
            'section',
            'ff-chat-recall-dialog'
        );

        dialog.setAttribute('role', 'dialog');
        dialog.setAttribute('aria-modal', 'true');

        const dialogTitleId =
            'ff-recall-title-' +
            Math.random().toString(36).slice(2);

        dialog.setAttribute(
            'aria-labelledby',
            dialogTitleId
        );

        const icon = make(
            'div',
            'ff-chat-recall-icon',
            '!'
        );

        icon.setAttribute('aria-hidden', 'true');

        const title = make(
            'h3',
            '',
            'Thu hồi tin nhắn?'
        );
        title.id = dialogTitleId;

        const detail = make(
            'p',
            '',
            'Tin nhắn sẽ được thay bằng “Tin nhắn đã được thu hồi” ở cả hai phía.'
        );

        const dialogActions = make(
            'div',
            'ff-chat-recall-actions'
        );

        const cancelRecallButton = make(
            'button',
            'ff-chat-recall-cancel',
            'Hủy bỏ'
        );

        const confirmRecallButton = make(
            'button',
            'ff-chat-recall-ok',
            'Thu hồi'
        );

        cancelRecallButton.type = 'button';
        confirmRecallButton.type = 'button';

        dialogActions.append(
            cancelRecallButton,
            confirmRecallButton
        );

        dialog.append(
            icon,
            title,
            detail,
            dialogActions
        );

        overlay.append(dialog);
        document.body.append(overlay);

        let recallMessage = null;
        let recallTrigger = null;

        // MENU BA CHAM
        function closeMenu() {
            if (!activeMenu) return;

            activeMenu.menu.hidden = true;

            activeMenu.trigger.setAttribute(
                'aria-expanded',
                'false'
            );

            activeMenu.wrap.classList.remove('is-open');
            activeMenu = null;
        }

        function toggleMenu(wrap, trigger, menu) {
            const same =
                activeMenu && activeMenu.menu === menu;

            closeMenu();

            if (same) return;

            menu.hidden = false;

            // Keep the whole menu inside the scrollable message area.
            const bounds = list.getBoundingClientRect();
            const anchor = wrap.getBoundingClientRect();
            const margin = 5;
            menu.style.maxHeight = '';
            const menuHeight = menu.offsetHeight;
            const above = anchor.top - bounds.top - margin;
            const below = bounds.bottom - anchor.bottom - margin;
            const openBelow = above < menuHeight && below > above;
            const availableHeight = Math.max(0, openBelow ? below : above);

            menu.style.maxHeight = availableHeight + 'px';
            menu.style.overflowY = 'auto';
            menu.style.bottom = openBelow ? 'auto' : 'calc(100% + 5px)';
            menu.style.top = openBelow ? 'calc(100% + 5px)' : 'auto';

            const menuWidth = menu.offsetWidth;
            const left = Math.max(bounds.left + margin,
                Math.min(anchor.right - menuWidth, bounds.right - margin - menuWidth));
            menu.style.right = (anchor.right - left - menuWidth) + 'px';

            trigger.setAttribute(
                'aria-expanded',
                'true'
            );

            wrap.classList.add('is-open');

            activeMenu = {
                wrap,
                trigger,
                menu
            };
        }

        // CHUYEN TIN NHAN CAN SUA VAO O CHAT
        function beginEdit(message) {
            if (busy) return;

            if (!editingMessage) {
                previousDraft = input.value;
            }

            editingMessage = message;

            editPreview.textContent =
                message.content || '';

            editBar.hidden = false;
            input.value = message.content || '';

            input.placeholder =
                'Chỉnh sửa tin nhắn...';

            send.textContent = 'Lưu';

            setError('');
            input.focus();

            input.setSelectionRange(
                input.value.length,
                input.value.length
            );
        }

        // HUY CHE DO CHINH SUA
        function cancelEdit(restoreDraft = true) {
            editingMessage = null;
            editBar.hidden = true;
            editPreview.textContent = '';

            input.placeholder = normalPlaceholder;
            send.textContent = 'Gửi';

            input.value = restoreDraft
                ? previousDraft
                : '';

            previousDraft = '';
        }

        cancelEditButton.addEventListener(
            'click',
            () => cancelEdit()
        );

        // MO BANG XAC NHAN THU HOI
        function openRecall(message, trigger) {
            if (busy) return;

            recallMessage = message;
            recallTrigger = trigger;
            overlay.hidden = false;

            cancelRecallButton.focus();
        }

        function closeRecall() {
            if (busy) return;

            overlay.hidden = true;
            recallMessage = null;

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

        // GIU BAN PHIM TRONG BANG XAC NHAN
        document.addEventListener('keydown', e => {
            if (
                overlay.hidden ||
                e.key !== 'Tab'
            ) {
                return;
            }

            const target = document.activeElement;

            if (
                e.shiftKey &&
                target === cancelRecallButton
            ) {
                e.preventDefault();
                confirmRecallButton.focus();
            } else if (
                !e.shiftKey &&
                target === confirmRecallButton
            ) {
                e.preventDefault();
                cancelRecallButton.focus();
            }
        });

        // BAM RA NGOAI DE DONG MENU BA CHAM
        list.addEventListener('scroll', closeMenu, { passive: true });
        window.addEventListener('resize', closeMenu);
        document.addEventListener('pointerdown', e => {
            if (
                activeMenu &&
                !activeMenu.wrap.contains(e.target)
            ) {
                closeMenu();
            }
        });

        // ESC DE DONG CAC CHE DO DANG MO
        root.addEventListener('keydown', e => {
            if (e.key !== 'Escape') return;

            if (!overlay.hidden) {
                closeRecall();
                e.stopPropagation();
                return;
            }

            if (activeMenu) {
                const t = activeMenu.trigger;
                closeMenu();
                t.focus();
                e.stopPropagation();
                return;
            }

            if (editingMessage) {
                cancelEdit();
                input.focus();
                e.stopPropagation();
                return;
            }

            if (isWidget && !panel.hidden) {
                panel.hidden = true;

                if (toggle) {
                    toggle.setAttribute(
                        'aria-expanded',
                        'false'
                    );
                }

            }
        });

        overlay.addEventListener('keydown', e => {
            if (e.key === 'Escape') {
                e.preventDefault();
                closeRecall();
            }
        });

        // GOI API CHAT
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

            if (
                response.status === 401 ||
                response.status === 403 ||
                response.redirected
            ) {
                throw new Error(
                    'Phiên đăng nhập hết hạn hoặc bạn không có quyền.'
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
                        'Tin nhắn không tồn tại hoặc bạn không có quyền.'
                    );
                }

                throw new Error(
                    'Không thể xử lý yêu cầu. Hãy kiểm tra kết nối và SQL Server.'
                );
            }

            const type =
                response.headers.get('content-type') || '';

            if (!type.includes('application/json')) {
                throw new Error(
                    'Máy chủ không trả về JSON.'
                );
            }

            return response.json();
        }

        // POST KEM CSRF
        function post(url, body) {
            const headers = {
                'Content-Type': 'application/json'
            };

            headers[
                root.dataset.csrfHeader || 'X-CSRF-TOKEN'
            ] = root.dataset.csrf || '';

            return api(url, {
                method: 'POST',
                headers,
                body: JSON.stringify(body)
            });
        }

        // VE DANH SACH TIN NHAN USER
        function draw(data) {
            const messages = Array.isArray(data.messages)
                ? data.messages
                : [];

            if (status) {
                status.textContent =
                    data.status ||
                    'Chưa có cuộc trò chuyện';
            }

            const next = JSON.stringify(messages);
            if (next === snapshot) return;

            snapshot = next;
            closeMenu();

            const oldScroll = list.scrollTop;
            const atBottom =
                list.scrollHeight -
                list.scrollTop -
                list.clientHeight < 90;

            list.replaceChildren();

            if (!messages.length) {
                visibleMessageIds = new Set();
                const intro = make(
                    'div',
                    'ff-chat-empty'
                );

                intro.append(
                    make('strong', '', 'Xin chào!'),
                    make(
                        'p',
                        '',
                        'Hãy để lại câu hỏi. FITFOOD sẽ phản hồi ngay khi có thể.'
                    )
                );

                list.append(intro);
                return;
            }

            for (const [index, message] of messages.entries()) {
                const own = message.sender === 'USER';
                const recalled = !!message.recalled;
                const nextMessage = messages[index + 1];
                const gap = nextMessage && message.sentAtMillis != null && nextMessage.sentAtMillis != null
                    ? nextMessage.sentAtMillis - message.sentAtMillis : null;
                const showDetails = !nextMessage || nextMessage.sender !== message.sender
                    || gap === null || gap < 0 || gap >= 20 * 60 * 1000;
                const previousMessage = messages[index - 1];
                const previousGap = previousMessage && previousMessage.sentAtMillis != null && message.sentAtMillis != null
                    ? message.sentAtMillis - previousMessage.sentAtMillis : null;
                const showSender = !previousMessage || previousMessage.sender !== message.sender
                    || previousGap === null || previousGap < 0 || previousGap >= 20 * 60 * 1000;

                const row = make(
                    'div',
                    'ff-chat-message ' +
                    (own ? 'is-own' : 'is-staff') +
                    (showSender ? ' is-group-start' : ' is-continuation')
                );

                if (visibleMessageIds && !visibleMessageIds.has(message.id)) {
                    row.classList.add('is-new');
                }

                if (showSender) row.append(
                    make(
                        'span',
                        'ff-chat-sender',
                        own ? 'Bạn' : 'Nhân viên FITFOOD'
                    )
                );

                // BONG BONG TIN NHAN VA DAU 3 CHAM
                const messageLine = make(
                    'div',
                    'ff-chat-message-line'
                );

                const bubble = make(
                    'div',
                    'ff-chat-bubble',
                    recalled
                        ? 'Tin nhắn đã được thu hồi'
                        : (message.content || '')
                );

                if (recalled) {
                    bubble.style.fontStyle = 'italic';
                }

                messageLine.append(bubble);

                if (
                    own &&
                    message.canManage &&
                    !recalled
                ) {
                    const wrap = make(
                        'div',
                        'ff-chat-menu-wrap'
                    );

                    const trigger = make(
                        'button',
                        'ff-chat-menu-trigger',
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
                        'ff-chat-menu-dropdown'
                    );

                    menu.hidden = true;
                    menu.setAttribute('role', 'menu');

                    const edit = make(
                        'button',
                        '',
                        '✎ Chỉnh sửa'
                    );

                    const recall = make(
                        'button',
                        'is-danger',
                        '↶ Thu hồi'
                    );

                    edit.type = 'button';
                    recall.type = 'button';

                    edit.setAttribute('role', 'menuitem');
                    recall.setAttribute('role', 'menuitem');

                    trigger.addEventListener('click', e => {
                        e.stopPropagation();
                        toggleMenu(wrap, trigger, menu);
                    });

                    edit.addEventListener('click', () => {
                        closeMenu();
                        beginEdit(message);
                    });

                    recall.addEventListener('click', () => {
                        closeMenu();
                        openRecall(message, trigger);
                    });

                    menu.append(edit, recall);
                    wrap.append(trigger, menu);
                    messageLine.append(wrap);
                }

                row.append(messageLine);

                if (showDetails) row.append(
                    make(
                        'small',
                        'ff-chat-time',
                        (message.sentAt || '') +
                        (
                            message.edited && !recalled
                                ? ' · Đã chỉnh sửa'
                                : ''
                        ) + (own && !recalled ? ' · ' + ({SENT: 'Đã gửi', DELIVERED: 'Đã nhận', SEEN: 'Đã xem'}[message.deliveryStatus] || 'Đã gửi') : '')
                    )
                );

                list.append(row);
            }

            visibleMessageIds = new Set(messages.map(message => message.id));

            // Neu tin dang sua da bi thu hoi o noi khac
            if (editingMessage) {
                const current = messages.find(
                    m => m.id === editingMessage.id
                );

                if (current && current.recalled) {
                    cancelEdit();

                    setError(
                        'Tin nhắn đang sửa đã được thu hồi.'
                    );
                }
            }

            list.scrollTop = atBottom
                ? list.scrollHeight
                : oldScroll;
        }

        // NUT XAC NHAN THU HOI
        confirmRecallButton.addEventListener(
            'click',
            async () => {
                if (busy || !recallMessage) return;

                busy = true;

                confirmRecallButton.disabled = true;
                cancelRecallButton.disabled = true;

                const message = recallMessage;

                try {
                    const data = await post(
                        '/api/support/messages/' +
                        encodeURIComponent(message.id) +
                        '/recall',
                        {}
                    );

                    overlay.hidden = true;
                    recallMessage = null;
                    recallTrigger = null;

                    if (
                        editingMessage &&
                        editingMessage.id === message.id
                    ) {
                        cancelEdit();
                    }

                    draw(data);
                    setError('');

                } catch (e) {
                    setError(
                        e.message ||
                        'Không thể thu hồi tin nhắn.'
                    );

                    overlay.hidden = true;
                    recallMessage = null;
                    recallTrigger = null;

                } finally {
                    busy = false;
                    confirmRecallButton.disabled = false;
                    cancelRecallButton.disabled = false;
                }
            }
        );

        // TAI LICH SU CHAT
        async function load(silent = false) {
            if (
                loading ||
                busy ||
                !overlay.hidden
            ) {
                return;
            }

            loading = true;

            try {
                const data = await api('/api/support/messages');
                if (!isWidget || !panel.hidden) draw(data);
                const visible = !document.hidden && document.hasFocus() && (!isWidget || !panel.hidden)
                    && list.scrollHeight - list.scrollTop - list.clientHeight < 90;
                const incoming = (data.messages || []).filter(m => m.sender === 'ADMIN' && (visible ? m.deliveryStatus !== 'SEEN' : m.deliveryStatus === 'SENT'));
                if (incoming.length) await post('/api/support/receipts', {throughId: Math.max(...incoming.map(m => m.id)), seen: visible});

                if (!silent) {
                    setError('');
                }

            } catch (e) {
                if (!silent) {
                    setError(
                        e.message ||
                        'Không tải được lịch sử chat.'
                    );
                }

            } finally {
                loading = false;
            }
        }

        function startPolling() {
            stopPolling();

            if (window.EventSource) {
                eventSource = new EventSource('/api/support/events');
                eventSource.addEventListener('connected', () => load(true));
                eventSource.addEventListener('chat-update', () => {
                    load(true);
                    setTimeout(() => load(true), 500);
                });
            }

            poller = setInterval(() => {
                if (!document.hidden) {
                    load(true);
                }
            }, 8000);
        }

        function stopPolling() {
            if (poller) clearInterval(poller);
            poller = null;
            if (eventSource) eventSource.close();
            eventSource = null;
        }

        document.addEventListener('visibilitychange', () => {
            if (!document.hidden) load(true);
        });
        window.addEventListener('focus', () => load(true));
        list.addEventListener('scroll', () => {
            if (list.scrollHeight - list.scrollTop - list.clientHeight < 90) load(true);
        });

        // MO CHAT
        if (toggle) {
            const placePanel = makeSupportDraggable(toggle, panel);
            toggle.addEventListener('click', () => {
                closeMenu();
                panel.hidden = !panel.hidden;

                toggle.setAttribute(
                    'aria-expanded',
                    String(!panel.hidden)
                );

                if (!panel.hidden) {
                    placePanel();
                    load();
                    startPolling();
                    input.focus();
                }
            });
        }

        // DONG CHAT
        if (closeButton) {
            closeButton.addEventListener('click', () => {
                closeMenu();
                panel.hidden = true;

                if (toggle) {
                    toggle.setAttribute(
                        'aria-expanded',
                        'false'
                    );
                    toggle.focus();
                }

            });
        }

        root.addEventListener('support-chat-refresh', () => load());

        // NUT GUI / LUU CHINH SUA
        form.addEventListener('submit', async e => {
            e.preventDefault();

            if (busy) return;

            const content = input.value.trim();

            if (!content || content.length > 1000) {
                setError(
                    'Tin nhắn phải có từ 1 đến 1000 ký tự.'
                );
                return;
            }

            busy = true;
            send.disabled = true;

            const editedId = editingMessage
                ? editingMessage.id
                : null;

            try {
                // Dang sua -> goi API edit
                // Gui moi -> goi API messages
                const url = editedId !== null
                    ? '/api/support/messages/' +
                      encodeURIComponent(editedId) +
                      '/edit'
                    : '/api/support/messages';

                const data = await post(url, {content});

                if (editedId !== null) {
                    cancelEdit();
                } else {
                    input.value = '';
                }

                draw(data);
                setError('');

            } catch (err) {
                setError(
                    err.message ||
                    'Không lưu được tin nhắn.'
                );

            } finally {
                busy = false;
                send.disabled = false;
                input.focus();
            }
        });

        input.addEventListener('keydown', e => {
            if (
                e.key === 'Enter' &&
                !e.shiftKey &&
                !e.isComposing
            ) {
                e.preventDefault();
                form.requestSubmit();
            }
        });

        load(true);
        startPolling();
    }
})();
