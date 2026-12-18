package com.fitfood.controller;

import com.fitfood.category.CartItem;
import java.util.HashSet;
import java.util.List;

final class CheckoutQuantityLimit {
    static final int MAX = 50;
    static final String MESSAGE = "Mỗi đơn hàng tối đa " + MAX
            + " sản phẩm. Nếu muốn đặt nhiều hơn, vui lòng liên hệ admin.";

    static boolean exceeded(List<CartItem> items) {
        long total = 0;
        var countedPlans = new HashSet<String>();
        for (CartItem item : items) {
            // Each meal plan is displayed as one selectable row in the cart.
            String plan = item.getMealPlanName();
            if (plan != null && !plan.isBlank() && !countedPlans.add(plan)) continue;
            total += item.getQuantity();
            if (total > MAX) return true;
        }
        return false;
    }
}
