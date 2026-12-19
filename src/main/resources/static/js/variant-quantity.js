window.FitFoodVariants = (() => {
    function showInfo(input) {
        const calories = Number(input.dataset.calories || 0);
        const info = document.createElement('small');
        info.className = 'variant-kcal';
        info.textContent = (calories > 0 ? '+' : '') + calories + ' kcal';

        const stock = input.dataset.stock;
        if (stock != null && stock !== '') {
            info.textContent += Number(stock) === 0 ? ' · Hết hàng' : ' · Còn ' + stock + ' phần';
            if (Number(stock) < Number(input.dataset.portions || 1)) {
                input.checked = false;
                input.disabled = true;
                if (Number(stock) > 0) info.textContent += ' (không đủ cho combo)';
            }
        }
        input.nextElementSibling.appendChild(info);
    }

    function selection(container) {
        const names = [], options = [];
        let price = 0, calories = 0;
        container.querySelectorAll('input:checked').forEach(input => {
            price += Number(input.dataset.price);
            calories += Number(input.dataset.calories);
            names.push(input.dataset.optionName);
            options.push(input.value + ':1');
        });
        return { price, calories, names, options: options.join(',') };
    }

    function stockWarning(container, portions) {
        for (const input of container.querySelectorAll('input:checked[data-stock]')) {
            if (input.dataset.stock === '') continue;
            const stock = Number(input.dataset.stock);
            const needed = portions * Number(input.dataset.portions || 1);
            if (needed <= stock) continue;
            return input.dataset.optionName + ' chỉ còn ' + stock + ' phần. Bạn đang chọn '
                + needed + ' phần. Vui lòng giảm số lượng món hoặc bỏ chọn topping này.';
        }
        return '';
    }

    function energy(calories, portions) {
        return 'Năng lượng từ tùy chọn: ' + calories * portions + ' kcal'
            + (portions > 1 ? ' (' + calories + ' kcal/phần)' : '');
    }

    return { showInfo, selection, energy, stockWarning };
})();
