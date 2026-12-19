package com.fitfood.controller;

import com.fitfood.category.CartItem;
import com.fitfood.combo.ComboService;
import jakarta.annotation.PostConstruct;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ToppingStock {
    private final JdbcTemplate db;

    public ToppingStock(JdbcTemplate db) {
        this.db = db;
    }

    @PostConstruct
    void ensureSchema() {
        db.execute("""
                IF COL_LENGTH('dbo.food_variant_options', 'stock') IS NULL
                    ALTER TABLE dbo.food_variant_options ADD stock INT NULL CHECK (stock >= 0)
                """);
        db.execute("""
                IF OBJECT_ID('dbo.fitfood_order_toppings', 'U') IS NULL
                    CREATE TABLE dbo.fitfood_order_toppings (
                        order_id BIGINT NOT NULL REFERENCES dbo.fitfood_orders(id) ON DELETE CASCADE,
                        option_id INT NOT NULL,
                        quantity INT NOT NULL CHECK (quantity > 0),
                        PRIMARY KEY (order_id, option_id)
                    )
                """);
    }

    static void addDish(Map<Long,Integer> needed, String options, int portions) {
        VariantPricing.counts(options).forEach((id, count) ->
                needed.merge(id, Math.multiplyExact(count, portions), Math::addExact));
    }

    public static String shortage(String name, int stock, int needed) {
        if (stock == 0) {
            return name + " đã hết hàng. Vui lòng bỏ chọn món này hoặc chọn topping khác.";
        }
        return name + " chỉ còn " + stock + " phần. Bạn đang chọn " + needed
                + " phần. Vui lòng giảm số lượng món hoặc bỏ bớt món có topping này.";
    }

    public String warningForCart(List<CartItem> items) {
        Map<Long,Integer> needed = new TreeMap<>();
        Map<Long,Map<Long,Integer>> combos = new HashMap<>();
        for (CartItem item : items) {
            if (item.getComboId() == null) {
                addDish(needed, item.getVariantOptions(), item.getQuantity());
                continue;
            }
            if ("0".equals(item.getComboOptions())) continue;
            var portions = combos.computeIfAbsent(item.getComboId(), this::comboPortions);
            for (long id : ComboService.optionIds(item.getComboOptions())) {
                needed.merge(id, portions.getOrDefault(id, 1) * item.getQuantity(), Math::addExact);
            }
        }
        return warning(needed);
    }

    private Map<Long,Integer> comboPortions(long comboId) {
        Map<Long,Integer> portions = new HashMap<>();
        db.query("""
                SELECT o.id, i.portions FROM dbo.fitfood_combo_items i
                JOIN dbo.food_variant_groups g ON g.food_id = i.product_id
                JOIN dbo.food_variant_options o ON o.group_id = g.id
                WHERE i.combo_id = ?
                """, rs -> { portions.put(rs.getLong(1), rs.getInt(2)); }, comboId);
        return portions;
    }

    public String warning(Map<Long,Integer> needed) {
        if (needed.isEmpty()) return null;
        String params = String.join(",", Collections.nCopies(needed.size(), "?"));
        var rows = db.queryForList("""
                SELECT id, option_name, stock FROM dbo.food_variant_options
                WHERE is_available = 1 AND id IN (""" + params + ") ORDER BY id", needed.keySet().toArray());
        for (var row : rows) {
            if (row.get("stock") == null) continue;
            int available = ((Number) row.get("stock")).intValue();
            int requested = needed.get(((Number) row.get("id")).longValue());
            if (requested > available) return shortage((String) row.get("option_name"), available, requested);
        }
        return rows.size() == needed.size() ? null : "Tùy chọn không còn bán. Vui lòng chọn lại món.";
    }

    // NULL = chưa quản lý tồn. Chỉ ghi nhận những phần thực sự đã trừ.
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(long orderId, Map<Long,Integer> needed) {
        for (var entry : needed.entrySet()) {
            long id = entry.getKey();
            int quantity = entry.getValue();
            var rows = db.queryForList("""
                    SELECT option_name, stock FROM dbo.food_variant_options WITH (UPDLOCK, HOLDLOCK)
                    WHERE id = ? AND is_available = 1
                    """, id);
            if (rows.isEmpty()) throw new IllegalArgumentException("Tùy chọn không còn bán. Vui lòng chọn lại món.");
            var option = rows.get(0);
            if (option.get("stock") == null) continue;
            if (db.update("""
                    UPDATE dbo.food_variant_options SET stock = stock - ?
                    WHERE id = ? AND stock >= ?
                    """, quantity, id, quantity) != 1) {
                throw new IllegalArgumentException(shortage((String) option.get("option_name"),
                        ((Number) option.get("stock")).intValue(), quantity));
            }
            db.update("INSERT INTO dbo.fitfood_order_toppings(order_id, option_id, quantity) VALUES (?, ?, ?)",
                    orderId, id, quantity);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(long orderId) {
        var rows = db.queryForList("""
                DELETE FROM dbo.fitfood_order_toppings OUTPUT DELETED.option_id, DELETED.quantity
                WHERE order_id = ?
                """, orderId);
        for (var row : rows) {
            db.update("UPDATE dbo.food_variant_options SET stock = stock + ? WHERE id = ?",
                    row.get("quantity"), row.get("option_id"));
        }
    }
}
