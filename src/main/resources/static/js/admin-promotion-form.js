(() => {
    const percent = document.querySelector('input[name="percentDiscount"]');
    const amount = document.querySelector('input[name="amountDiscount"]');
    if (!percent || !amount) return;

    const type = document.querySelector('select[name="promotionType"]');
    const foodFields = document.querySelectorAll('.promo-food-discount');

    function updateDiscountFields() {
        const freeShipping = type && type.value === 'FREE_SHIPPING';
        foodFields.forEach(field => {
            field.hidden = freeShipping;
            field.querySelectorAll('input').forEach(input => { input.disabled = freeShipping; });
        });
        if (freeShipping) return;
        const hasPercent = percent.value !== '';
        const hasAmount = amount.value !== '';
        percent.disabled = hasAmount && !hasPercent;
        amount.disabled = hasPercent && !hasAmount;
    }

    if (type) type.addEventListener('change', updateDiscountFields);
    percent.addEventListener('input', updateDiscountFields);
    amount.addEventListener('input', updateDiscountFields);
    updateDiscountFields();
})();
