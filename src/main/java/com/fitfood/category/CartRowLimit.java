package com.fitfood.category;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class CartRowLimit {
    public static final int MAX = 25;
    public static final String MESSAGE = "Vượt quá giới hạn: giỏ hàng chỉ được thêm tối đa 25 sản phẩm.";

    private CartRowLimit() {}

    public static boolean isFull(List<CartItem> items) {
        if (items == null) return false;
        int rows = 0;
        Set<String> plans = new HashSet<>();
        for (CartItem item : items) {
            String plan = item.getMealPlanName();
            if (plan != null && !plan.isBlank() && !plans.add(plan)) continue;
            if (++rows >= MAX) return true;
        }
        return false;
    }
}
