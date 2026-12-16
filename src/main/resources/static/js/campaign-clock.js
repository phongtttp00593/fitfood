(() => {
  const clocks = document.querySelectorAll("[data-sale-end]");
  if (!clocks.length) return;
  function tick() {
    const now = Date.now();
    let running = false;
    for (const clock of clocks) {
      const seconds = Math.ceil((Number(clock.dataset.saleEnd) - now) / 1000);
      if (seconds <= 0) {
        clock.textContent = "Đã kết thúc · Tải lại để cập nhật giá";
        continue;
      }
      running = true;
      const parts = [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60];
      clock.textContent = "Còn " + parts.map(n => String(n).padStart(2, "0")).join(":");
    }
    if (running) setTimeout(tick, 1000);
  }
  tick();
})();
