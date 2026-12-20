package com.fitfood.controller;

import com.fitfood.combo.ComboService;
import com.fitfood.promotion.PromotionUsageService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderCancellationService {
    private final JdbcTemplate jdbc;
    private final ComboService combos;
    private final ToppingStock toppings;
    private final PromotionUsageService promotions;

    public OrderCancellationService(JdbcTemplate jdbc, ComboService combos, ToppingStock toppings,
                                    PromotionUsageService promotions) {
        this.jdbc = jdbc;
        this.combos = combos;
        this.toppings = toppings;
        this.promotions = promotions;
    }

    // Only the transaction that changed the order to Đã hủy may release it.
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(long orderId) {
        promotions.releaseForOrder(orderId);
        combos.release(orderId);
        toppings.release(orderId);
        jdbc.update("""
            UPDATE p SET stock = COALESCE(p.stock, 0) + r.qty
            FROM dbo.fitfood_products p
            JOIN (
                SELECT product_id, SUM(quantity) AS qty
                FROM dbo.fitfood_order_items
                WHERE order_id = ? AND combo_id IS NULL
                  AND COALESCE(product_name, N'') NOT LIKE N'Gói ăn:%'
                GROUP BY product_id
            ) r ON r.product_id = p.id
            """, orderId);
        jdbc.update("""
            DELETE FROM dbo.fitfood_deliveries
            WHERE order_id = ? AND status = N'Chờ giao'
            """, orderId);
    }
}
