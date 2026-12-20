(() => {
  const root = document.querySelector('.nutrition-chat[data-url]'); if (!root) return;
  const toggle = root.querySelector('.nutrition-toggle'), panel = root.querySelector('.nutrition-panel');
  if (toggle && !toggle.querySelector('.nutrition-toggle-icon')) {
    const raw = (toggle.textContent || '').trim().replace(/^✦\s*/, '') || 'Tư vấn dinh dưỡng';
    toggle.innerHTML = `<span class="nutrition-toggle-icon" aria-hidden="true">✦</span><span class="nutrition-toggle-label"></span>`;
    toggle.querySelector('.nutrition-toggle-label').textContent = raw;
  }
  const messages = root.querySelector('.nutrition-messages'), form = root.querySelector('form'), input = root.querySelector('input');
  const send = form.querySelector('button'), history = [];
  function show(open) {
    panel.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
    if (open) {
      input.focus();
      requestAnimationFrame(() => { messages.scrollTop = messages.scrollHeight; });
    }
  }
  toggle.addEventListener('click', () => show(panel.hidden));
  root.querySelector('.nutrition-close').addEventListener('click', () => show(false));
  function bubble(text, user) { const el = document.createElement('div'); el.className = 'nutrition-bubble' + (user ? ' user' : ''); el.textContent = text; messages.append(el); messages.scrollTop = messages.scrollHeight; return el; }
  function formatAnswer(element, text) {
    element.replaceChildren();
    element.classList.add('nutrition-formatted');
    let list = null;
    function inline(parent, value) {
      const pattern = /(\*\*[^*\n]+\*\*|__[^_\n]+__|\*[^*\n]+\*|_[^_\n]+_)/g;
      let offset = 0;
      for (const match of value.matchAll(pattern)) {
        parent.append(document.createTextNode(value.slice(offset, match.index)));
        const bold = match[0].startsWith('**') || match[0].startsWith('__');
        const child = document.createElement(bold ? 'strong' : 'em');
        child.textContent = match[0].slice(bold ? 2 : 1, bold ? -2 : -1);
        parent.append(child);
        offset = match.index + match[0].length;
      }
      parent.append(document.createTextNode(value.slice(offset)));
    }
    for (const line of text.split(/\r?\n/)) {
      const bullet = line.match(/^\s*[-*+]\s+(.+)$/);
      const numbered = line.match(/^\s*\d+[.)]\s+(.+)$/);
      const heading = line.match(/^\s*#{1,6}\s+(.+)$/);
      if (bullet || numbered) {
        const type = bullet ? 'ul' : 'ol';
        if (!list || list.tagName.toLowerCase() !== type) {
          list = document.createElement(type);
          element.append(list);
        }
        const item = document.createElement('li');
        inline(item, (bullet || numbered)[1]);
        list.append(item);
      } else {
        list = null;
        const block = document.createElement(heading ? 'strong' : 'div');
        if (heading) block.className = 'nutrition-heading';
        inline(block, heading ? heading[1] : line);
        if (!line.trim()) block.classList.add('nutrition-empty-line');
        element.append(block);
      }
    }
  }
  function typeAnswer(element, text) {
    formatAnswer(element, text);
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches || !text) {
      return Promise.resolve();
    }
    const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
    const nodes = [];
    while (walker.nextNode()) nodes.push({ node: walker.currentNode, chars: Array.from(walker.currentNode.textContent) });
    const total = nodes.reduce((sum, item) => sum + item.chars.length, 0);
    const duration = Math.min(2400, Math.max(500, total * 8));
    nodes.forEach(item => { item.node.textContent = ''; });
    element.classList.add('is-typing');
    messages.setAttribute('aria-live', 'off');
    return new Promise(resolve => {
      let start;
      function frame(now) {
        if (start === undefined) start = now;
        const follow = messages.scrollHeight - messages.scrollTop - messages.clientHeight < 80;
        const progress = Math.min(1, (now - start) / duration);
        let remaining = Math.ceil(progress * total);
        nodes.forEach(item => {
          item.node.textContent = item.chars.slice(0, remaining).join('');
          remaining = Math.max(0, remaining - item.chars.length);
        });
        if (follow) messages.scrollTop = messages.scrollHeight;
        if (progress < 1) requestAnimationFrame(frame);
        else {
          element.classList.remove('is-typing');
          messages.setAttribute('aria-live', 'polite');
          resolve();
        }
      }
      requestAnimationFrame(frame);
    });
  }
  function renderDishes(dishes) {
    dishes.forEach(dish => {
      const link = document.createElement('a'); link.className = 'nutrition-dish'; link.href = root.dataset.productUrl + '?id=' + encodeURIComponent(dish.id);
      const image = document.createElement('img'); image.className = 'nutrition-dish-image'; image.alt = ''; image.loading = 'lazy';
      image.src = dish.imageUrl || root.dataset.fallbackImage;
      image.addEventListener('error', () => { image.src = root.dataset.fallbackImage; }, { once: true });
      const details = document.createElement('div'); details.className = 'nutrition-dish-details';
      const name = document.createElement('strong'); name.textContent = dish.name; details.append(name);
      const price = document.createElement('span');
      const sale = dish.salePercent != null ? (dish.flashSale ? 'Flash Sale' : 'Sale') + ' -' + dish.salePercent + '% · ' : '';
      price.textContent = sale + Number(dish.price).toLocaleString('vi-VN') + ' ₫ · Xem món →'; details.append(price);
      link.append(image, details); messages.append(link);
    });
    messages.scrollTop = messages.scrollHeight;
  }
  send.disabled = true;
  fetch(root.dataset.url).then(response => {
    if (!response.ok) throw new Error();
    return response.json();
  }).then(items => {
    items.forEach(item => { bubble(item.question, true); formatAnswer(bubble('', false), item.response.answer); renderDishes(item.response.dishes); });
  }).catch(() => bubble('Không tải được lịch sử trò chuyện. Hãy tải lại trang để thử lại.', false))
    .finally(() => { send.disabled = false; });
  form.addEventListener('submit', async event => {
    event.preventDefault(); if (send.disabled) return;
    const message = input.value.trim(); if (!message) return;
    input.value = ''; bubble(message, true); const pending = bubble('Đang tư vấn', false); pending.classList.add('is-waiting'); send.disabled = true;
    try {
      const response = await fetch(root.dataset.url, {method:'POST', headers:{'Content-Type':'application/json', [root.dataset.csrfHeader]:root.dataset.csrf}, body:JSON.stringify({message, history})});
      if (!response.ok) throw new Error(response.status === 503 ? 'Chatbot chưa được cấu hình khóa Gemini API.' : 'Không thể kết nối dịch vụ tư vấn lúc này. Vui lòng thử lại sau.');
      const data = await response.json(); pending.classList.remove('is-waiting');
      await typeAnswer(pending, data.answer);
      history.push({role:'user', text:message}, {role:'model', text:data.answer}); if (history.length > 10) history.splice(0, history.length - 10);
      renderDishes(data.dishes);
    } catch (error) { pending.classList.remove('is-waiting'); pending.textContent = error.message || 'Đã xảy ra lỗi. Vui lòng thử lại.'; }
    finally { send.disabled = false; messages.scrollTop = messages.scrollHeight; }
  });
})();
