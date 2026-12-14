(function () {
    'use strict';
    const form = document.getElementById('contactForm');
    if (!form) return;
    const status = document.getElementById('contactFormStatus');
    const submit = form.querySelector('button[type="submit"]');

    form.addEventListener('submit', async function (event) {
        event.preventDefault();
        const fields = new FormData(form);
        const value = name => String(fields.get(name) || '').trim();
        if (['name', 'email', 'phone', 'subject', 'message'].some(name => !value(name))) {
            status.textContent = 'Vui lòng điền đầy đủ thông tin.';
            return;
        }
        const content = `Góp ý liên hệ\nHọ tên: ${value('name')}\nEmail: ${value('email')}\nSố điện thoại: ${value('phone')}\nChủ đề: ${value('subject')}\nNội dung: ${value('message')}`;
        if (content.length > 1000) {
            status.textContent = 'Nội dung quá dài, vui lòng rút ngắn lời nhắn.';
            return;
        }
        submit.disabled = true;
        status.textContent = 'Đang gửi lời nhắn…';
        try {
            const response = await fetch(form.dataset.api, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json', [form.dataset.csrfHeader]: form.dataset.csrf },
                body: JSON.stringify({ content })
            });
            if (!response.ok || response.redirected) throw new Error('request failed');
            status.textContent = 'Đã gửi lời nhắn. Bạn có thể xem phản hồi trong cuộc trò chuyện bên dưới.';
            form.elements.subject.value = '';
            form.elements.message.value = '';
            document.querySelector('.contact-conversation [data-support-chat]')
                ?.dispatchEvent(new Event('support-chat-refresh'));
        } catch (error) {
            status.textContent = 'Không thể gửi lời nhắn. Vui lòng kiểm tra kết nối hoặc đăng nhập lại và thử lại.';
        } finally {
            submit.disabled = false;
        }
    });
}());
