(() => {
    const percent = document.querySelector('input[name="percentDiscount"]');
    const amount = document.querySelector('input[name="amountDiscount"]');
    if (!percent || !amount) return;

    function updateDiscountFields() {
        const hasPercent = percent.value !== '';
        const hasAmount = amount.value !== '';
        percent.disabled = hasAmount && !hasPercent;
        amount.disabled = hasPercent && !hasAmount;
    }

    percent.addEventListener('input', updateDiscountFields);
    amount.addEventListener('input', updateDiscountFields);
    updateDiscountFields();
})();
