package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class VariantPricing {
    private final JdbcTemplate db;

    public VariantPricing(JdbcTemplate db) {
        this.db = db;
    }

    @jakarta.annotation.PostConstruct
    void ensureOrderOptions() {
        db.execute("""
                IF COL_LENGTH('dbo.fitfood_order_items','variant_options') IS NULL
                ALTER TABLE dbo.fitfood_order_items ADD variant_options varchar(500) NULL
                """);
    }

    record Option(long groupId, boolean multiple, int limit, long id, String name, BigDecimal price,
                  int calories, boolean required) {}
    record Selection(String options, String name, BigDecimal extraPrice, long calories) {}

    // Lưu theo cặp id:số lượng cho mỗi phần món, theo thứ tự hiển thị.
    Selection resolve(long productId, String options) {
        return resolve(productId, options, true);
    }

    static Map<Long,Integer> counts(String options) {
        Map<Long, Integer> counts = new HashMap<>();
        if (options != null && !options.isBlank()) {
            for (String entry : options.split(",", -1)) {
                String[] pair = entry.split(":", -1);
                if (pair.length != 2) throw new IllegalArgumentException("Tùy chọn không hợp lệ.");
                long id = Long.parseLong(pair[0]);
                int count = Integer.parseInt(pair[1]);
                if (id < 1 || count < 1 || count > 50 || counts.put(id, count) != null)
                    throw new IllegalArgumentException("Tùy chọn bị lặp hoặc số lượng ngoài khoảng 1–50.");
            }
        }
        return counts;
    }

    Selection resolve(long productId, String options, boolean requireComplete) {
        Map<Long,Integer> counts = counts(options);
        if (counts.values().stream().anyMatch(count -> count != 1))
            throw new IllegalArgumentException("Mỗi loại topping chỉ được chọn một lần cho mỗi suất.");
        List<Option> available = db.query("""
                SELECT g.id, g.allow_multiple, g.max_select, o.id, o.option_name, o.extra_price, o.extra_calories, g.is_required
                FROM dbo.food_variant_groups g
                LEFT JOIN dbo.food_variant_options o ON o.group_id = g.id AND o.is_available = 1 AND (o.stock IS NULL OR o.stock > 0)
                WHERE g.food_id = ?
                ORDER BY g.sort_order, g.id, o.id
                """, (rs, row) -> new Option(rs.getLong(1), rs.getBoolean(2), rs.getInt(3),
                        rs.getLong(4), rs.getString(5), rs.getBigDecimal(6), rs.getInt(7), requireComplete && rs.getBoolean(8)), productId);
        return calculate(available, counts);
    }

    static Selection calculate(List<Option> available, Map<Long, Integer> counts) {
        Map<Long, Integer> groupSizes = new HashMap<>();
        StringJoiner encoded = new StringJoiner(",");
        List<String> names = new ArrayList<>();
        BigDecimal price = BigDecimal.ZERO;
        long calories = 0;
        for (Option option : available) {
            Integer count = counts.get(option.id);
            if (count == null) continue;
            int limit = option.multiple ? Math.max(1, option.limit) : 1;
            if ((!option.multiple && count != 1) || groupSizes.merge(option.groupId, 1, Integer::sum) > limit)
                throw new IllegalArgumentException("Vượt giới hạn lựa chọn của nhóm.");
            encoded.add(option.id + ":" + count);
            names.add(option.name + (count > 1 ? " × " + count : ""));
            price = price.add(option.price.multiply(BigDecimal.valueOf(count)));
            calories += (long) option.calories * count;
        }
        if (names.size() != counts.size()) throw new IllegalArgumentException("Tùy chọn không khả dụng.");
        if (available.stream().anyMatch(o -> o.required && !groupSizes.containsKey(o.groupId)))
            throw new IllegalArgumentException("Vui lòng chọn đủ nhóm bắt buộc.");
        String name = String.join(" • ", names);
        if (name.length() > 200 || encoded.length() > 500)
            throw new IllegalArgumentException("Danh sách tùy chọn quá dài.");
        return new Selection(names.isEmpty() ? null : encoded.toString(), names.isEmpty() ? null : name, price, calories);
    }
}
