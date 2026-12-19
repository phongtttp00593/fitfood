
package com.fitfood.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

@Controller
@RequestMapping
public class ProductVariantController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private VariantPricing pricing;

    private int optionStock(Object raw) {
        int quantity = Integer.parseInt(String.valueOf(raw));
        if (quantity < 0)
            throw new IllegalArgumentException("Tồn kho phải là số nguyên không âm.");
        return quantity;
    }

    @PostMapping("/api/admin/variants/option/{id}/stock")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> updateStock(@PathVariable long id, @RequestBody Map<String, Object> payload) {
        try {
            int quantity = optionStock(payload.get("stock"));
            Integer previous = payload.get("previous_stock") == null ? null : optionStock(payload.get("previous_stock"));
            int updated = jdbcTemplate.update("""
                    UPDATE o SET stock = ?
                    FROM dbo.food_variant_options o
                    JOIN dbo.food_variant_groups g ON g.id = o.group_id
                    WHERE o.id = ? AND g.allow_multiple = 1 AND COALESCE(o.stock, -1) = ?
                    """, quantity, id, previous == null ? -1 : previous);
            if (updated == 0) throw new IllegalArgumentException("Tồn kho đã thay đổi hoặc topping không còn tồn tại. Bấm Lọc để cập nhật lại.");
            return ResponseEntity.ok(Map.of("status", "success", "message", "Đã lưu tồn kho topping."));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // TRANG QUAN LY BIEN THE
    // GET /admin/variants
    // =========================================
    @GetMapping("/admin/variants")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public String openAdminVariantsPage() {
        // Render giao diện quản trị thật; API JSON vẫn được giữ ở các endpoint bên dưới.
        return "admin-variants";
    }

    // =========================================
    // 1. LAY DANH SACH MON AN TU SQL SERVER
    // GET /api/admin/variants/foods
    // =========================================
    @ResponseBody
    @GetMapping("/api/admin/variants/foods")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> getFoodsForAdmin() {
        try {
            String sql = """
                SELECT id, name, price
                FROM dbo.fitfood_products
                ORDER BY id
                """;

            List<Map<String, Object>> foods =
                    jdbcTemplate.queryForList(sql);

            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "foods", foods
            ));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 2. HAM LAY CAC NHOM BIEN THE
    // =========================================
    private List<Map<String, Object>> loadVariantGroups(Long foodId) {
        String groupSql = """
            SELECT id, group_name,
                   is_required, allow_multiple,
                   max_select, sort_order
            FROM dbo.food_variant_groups
            WHERE food_id = ?
            ORDER BY sort_order, id
            """;

        List<Map<String, Object>> groups =
                jdbcTemplate.queryForList(groupSql, foodId);

        String optionSql = """
            SELECT id, option_name, extra_price,
                   extra_calories, stock, is_default,
                   is_available
            FROM dbo.food_variant_options
            WHERE group_id = ?
            ORDER BY id
            """;

        for (Map<String, Object> group : groups) {
            Long groupId = ((Number) group.get("id")).longValue();

            List<Map<String, Object>> options =
                    jdbcTemplate.queryForList(optionSql, groupId);

            group.put("options", options);
        }

        return groups;
    }

    // =========================================
    // 3. API BIEN THE CHO KHACH HANG
    // GET /api/foods/{id}/variants
    // =========================================
    @ResponseBody
    @GetMapping("/api/foods/{id}/variants")
    public ResponseEntity<?> getFoodVariants(@PathVariable Long id) {
        try {
            List<Map<String, Object>> groups = loadVariantGroups(id);

            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "food_id", id,
                    "variant_groups", groups
            ));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 4. API BIEN THE CHO ADMIN
    // GET /api/admin/variants/food/{foodId}
    // =========================================
    @ResponseBody
    @GetMapping("/api/admin/variants/food/{foodId}")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> getVariantsForAdmin(@PathVariable Long foodId) {
        try {
            List<Map<String, Object>> groups = loadVariantGroups(foodId);

            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "variant_groups", groups
            ));
        } catch (Exception e) {
            return error(e);
        }
    }

    @ResponseBody
    @DeleteMapping("/api/admin/variants/group/{id}")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> deleteVariantGroup(@PathVariable Long id) {
        try {
            int deleted = jdbcTemplate.update("DELETE FROM dbo.food_variant_groups WHERE id = ?", id);
            if (deleted == 0) {
                return ResponseEntity.status(404).body(Map.of("status", "error", "message", "Không tìm thấy nhóm biến thể."));
            }
            return ResponseEntity.ok(Map.of("status", "success", "message", "Đã xóa nhóm biến thể."));
        } catch (Exception e) {
            return error(e);
        }
    }

    @ResponseBody
    @DeleteMapping("/api/admin/variants/option/{id}")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> deleteVariantOption(@PathVariable Long id) {
        try {
            int deleted = jdbcTemplate.update("DELETE FROM dbo.food_variant_options WHERE id = ?", id);
            if (deleted == 0) {
                return ResponseEntity.status(404).body(Map.of("status", "error", "message", "Không tìm thấy tùy chọn."));
            }
            return ResponseEntity.ok(Map.of("status", "success", "message", "Đã xóa tùy chọn."));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 5. THEM NHOM BIEN THE
    // POST /api/admin/variants/group/add
    // =========================================
    @ResponseBody
    @PostMapping("/api/admin/variants/group/add")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> addVariantGroup(
            @RequestBody Map<String, Object> payload) {
        try {
            Long foodId = Long.valueOf(payload.get("food_id").toString());
            String groupName = payload.get("group_name").toString().trim();

            boolean isRequired = Boolean.parseBoolean(
                    payload.get("is_required").toString());

            boolean allowMultiple = Boolean.parseBoolean(
                    payload.get("allow_multiple").toString());

            int maxSelect = Integer.parseInt(
                    payload.get("max_select").toString());

            if (groupName.isEmpty() || maxSelect < 1) {
                throw new IllegalArgumentException(
                        "Tên nhóm hoặc số lượng chọn không hợp lệ");
            }

            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM dbo.fitfood_products WHERE id = ?",
                    Integer.class, foodId);

            if (count == null || count == 0) {
                throw new IllegalArgumentException("Món ăn không tồn tại");
            }

            String sql = """
                INSERT INTO dbo.food_variant_groups
                (food_id, group_name, is_required,
                 allow_multiple, max_select)
                VALUES (?, ?, ?, ?, ?)
                """;

            jdbcTemplate.update(
                    sql, foodId, groupName,
                    isRequired, allowMultiple, maxSelect);

            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã thêm nhóm biến thể thành công!"
            ));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 6. THEM TUY CHON BIEN THE
    // POST /api/admin/variants/option/add
    // =========================================
    @ResponseBody
    @PostMapping("/api/admin/variants/option/add")
    @PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')")
    public ResponseEntity<?> addVariantOption(
            @RequestBody Map<String, Object> payload) {
        try {
            Long groupId = Long.valueOf(payload.get("group_id").toString());
            String optionName = payload.get("option_name").toString().trim();

            BigDecimal extraPrice = new BigDecimal(
                    payload.get("extra_price").toString());

            int extraCalories = Integer.parseInt(
                    payload.get("extra_calories").toString());

            boolean isDefault = Boolean.parseBoolean(
                    payload.get("is_default").toString());

            if (optionName.isEmpty()) {
                throw new IllegalArgumentException(
                        "Tên tùy chọn không được để trống");
            }

            Integer quantity = payload.get("stock") == null ? null : optionStock(payload.get("stock"));
            Integer groupCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM dbo.food_variant_groups WHERE id = ? AND (allow_multiple = 1 OR ? = 0)",
                    Integer.class, groupId, quantity == null ? 0 : 1);

            if (groupCount == null || groupCount == 0) {
                throw new IllegalArgumentException(
                        "Chỉ quản lý tồn kho topping trong nhóm chọn nhiều.");
            }

            String sql = """
                INSERT INTO dbo.food_variant_options
                (group_id, option_name, extra_price,
                 extra_calories, is_default, stock)
                VALUES (?, ?, ?, ?, ?, ?)
                """;

            jdbcTemplate.update(
                    sql, groupId, optionName,
                    extraPrice, extraCalories, isDefault, quantity);

            return ResponseEntity.ok(Map.of(
                    "status", "success",
                    "message", "Đã thêm tùy chọn thành công!"
            ));
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 7. TINH GIA MON AN KEM BIEN THE
    // POST /api/foods/add-to-cart
    // =========================================
    @ResponseBody
    @PostMapping("/api/foods/add-to-cart")
    public ResponseEntity<?> addToCartWithVariants(
            @RequestBody Map<String, Object> payload) {
        try {
            Long foodId = Long.valueOf(payload.get("food_id").toString());
            int quantity = Integer.parseInt(payload.get("quantity").toString());

            if (quantity <= 0) {
                throw new IllegalArgumentException(
                        "Số lượng phải lớn hơn 0");
            }

            BigDecimal basePrice = jdbcTemplate.queryForObject(
                    """
                    SELECT price
                    FROM dbo.fitfood_products
                    WHERE id = ?
                    """,
                    BigDecimal.class, foodId);

            if (basePrice == null) {
                throw new IllegalArgumentException(
                        "Không tìm thấy giá món ăn");
            }

            Object rawOptions = payload.get("options");

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> selectedOptions =
                    rawOptions instanceof List
                            ? (List<Map<String, Object>>) rawOptions
                            : List.of();

            StringJoiner options = new StringJoiner(",");
            for (Map<String, Object> selected : selectedOptions) {
                long id = Long.parseLong(selected.get("option_id").toString());
                int count = Integer.parseInt(selected.getOrDefault("quantity", 1).toString());
                options.add(id + ":" + count);
            }
            var selection = pricing.resolve(foodId, options.toString(), false);
            BigDecimal unitPrice = basePrice.add(selection.extraPrice());

            if (unitPrice.signum() < 0) {
                throw new IllegalArgumentException(
                        "Giá món ăn không hợp lệ");
            }

            BigDecimal totalPrice = unitPrice.multiply(
                    BigDecimal.valueOf(quantity));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "success");
            result.put("message", "Đã tính giá. Chưa lưu giỏ hàng.");
            result.put("food_id", foodId);
            result.put("quantity", quantity);
            result.put("unit_price", unitPrice);
            result.put("total_price", totalPrice);
            // Sản phẩm chưa có kcal nền, chỉ tính năng lượng của các tùy chọn.
            long calories = Math.multiplyExact(selection.calories(), quantity);
            result.put("extra_calories_per_unit", selection.calories());
            result.put("extra_calories_total", calories);
            result.put("total_calories", calories);

            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return error(e);
        }
    }

    // =========================================
    // 8. TRA VE LOI API
    // =========================================
    private ResponseEntity<?> error(Exception e) {
        return ResponseEntity.badRequest().body(Map.of(
                "status", "error",
                "message", String.valueOf(e.getMessage())
        ));
    }
}
