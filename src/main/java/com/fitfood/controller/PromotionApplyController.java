
package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.promotion.Promotion;
import com.fitfood.promotion.PromotionService;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PromotionApplyController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.CampaignService campaigns;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.PromotionUsageService promotionUsage;



    private final PromotionService promotionService;
    private final AppUserRepository appUserRepository;
    private final JdbcTemplate jdbcTemplate;

    public PromotionApplyController(
            PromotionService promotionService,
            AppUserRepository appUserRepository,
            JdbcTemplate jdbcTemplate) {

        this.promotionService = promotionService;
        this.appUserRepository = appUserRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    // LẤY ID NGƯỜI DÙNG ĐANG ĐĂNG NHẬP
    private Long getCurrentUserId(Authentication authentication) {

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }

        return appUserRepository
                .findByEmailIgnoreCase(authentication.getName())
                .map(AppUser::getId)
                .orElse(null);
    }

    // LẤY TẤT CẢ MÓN TRONG GIỎ HÀNG
    private List<Map<String, Object>> getCartItems(Long userId) {

        String sql = """
            SELECT
                ci.id AS itemId,
                p.id AS productId,
                p.name AS productName,
                p.image_url AS imageUrl,
                ci.quantity AS quantity, ci.combo_id AS comboId, ci.meal_plan_name AS planName,
                ci.unit_price AS unitPrice,
                CAST(ci.unit_price * ci.quantity
                     AS DECIMAL(18,2)) AS lineTotal
            FROM dbo.fitfood_carts c
            JOIN dbo.fitfood_cart_items ci
                ON ci.cart_id = c.id
            JOIN dbo.fitfood_products p
                ON p.id = ci.product_id
            WHERE c.user_id = ?
                AND p.active = 1
                AND ci.quantity > 0
            ORDER BY ci.id
            """;

        var rows = jdbcTemplate.queryForList(sql, userId);
        var deals = campaigns.active();
        for (var row : rows) {
            var deal = deals.get(((Number) row.get("productId")).longValue());
            if (deal == null || row.get("comboId") != null || row.get("planName") != null) continue;
            var unit = deal.apply((BigDecimal) row.get("unitPrice"));
            row.put("unitPrice", unit);
            row.put("lineTotal", unit.multiply(BigDecimal.valueOf(((Number) row.get("quantity")).longValue())));
        }
        return rows;
    }

    // TÍNH TỔNG TIỀN TẤT CẢ CÁC MÓN
    private BigDecimal calculateSubtotal(
            List<Map<String, Object>> items) {

        BigDecimal subtotal = BigDecimal.ZERO;

        for (Map<String, Object> item : items) {

            BigDecimal lineTotal =
                    (BigDecimal) item.get("lineTotal");

            subtotal = subtotal.add(lineTotal);
        }

        return subtotal;
    }

    // API LẤY GIỎ HÀNG THỰC TẾ
    @GetMapping(value = "/cart", params = "cartData")
    public ResponseEntity<Map<String, Object>> getCartData(
            Authentication authentication) {

        Long userId = getCurrentUserId(authentication);

        if (userId == null) {
            return ResponseEntity.ok(Map.of(
                    "success", false,
                    "message", "Vui lòng đăng nhập để xem giỏ hàng."
            ));
        }

        List<Map<String, Object>> items = getCartItems(userId);

        BigDecimal subtotal = calculateSubtotal(items);

        BigDecimal shipping = BigDecimal.ZERO;

        BigDecimal total = subtotal.add(shipping);

        return ResponseEntity.ok(Map.of(
                "success", true,
                "items", items,
                "subtotal", subtotal,
                "shipping", shipping,
                "total", total
        ));
    }

    // API KIỂM TRA VÀ ÁP DỤNG MÃ KHUYẾN MÃI
    @GetMapping(value = "/cart", params = "promo")
    public ResponseEntity<Map<String, Object>> applyPromotion(
            @RequestParam("promo") String code,
            @RequestParam(value = "selectedIds", required = false) String selectedIds,
            Authentication authentication) {

        // 1. Xác định người dùng
        Long userId = getCurrentUserId(authentication);

        if (userId == null) {
            return error(
                    "Vui lòng đăng nhập để áp dụng mã!",
                    BigDecimal.ZERO
            );
        }

        List<Map<String, Object>> selectedItems = getCartItems(userId);
        if (selectedIds != null) {
            var ids = java.util.Arrays.stream(selectedIds.split(","))
                    .filter(id -> id.matches("[0-9]+"))
                    .collect(java.util.stream.Collectors.toSet());
            var plans = selectedItems.stream()
                    .filter(item -> ids.contains(item.get("itemId").toString()))
                    .map(item -> item.get("planName"))
                    .filter(java.util.Objects::nonNull)
                    .collect(java.util.stream.Collectors.toSet());
            selectedItems = selectedItems.stream().filter(item ->
                    ids.contains(item.get("itemId").toString()) ||
                    (item.get("planName") != null && plans.contains(item.get("planName")))).toList();
        }
        BigDecimal subtotal = calculateSubtotal(selectedItems);
        BigDecimal eligibleSubtotal = subtotal;
        BigDecimal shipping = BigDecimal.ZERO;

        BigDecimal originalTotal =
                subtotal.add(shipping);

        // 3. Kiểm tra giỏ hàng rỗng
        if (subtotal.signum() <= 0 || eligibleSubtotal.signum() <= 0) {

            return error(
                    "Giỏ hàng chưa có món để áp dụng khuyến mãi!",
                    originalTotal
            );
        }

        // 4. Kiểm tra mã trống
        if (code == null || code.isBlank()) {
            return error(
                    "Vui lòng nhập mã khuyến mãi!",
                    originalTotal
            );
        }

        String normalizedCode =
                code.trim().toUpperCase(Locale.ROOT);

        if (normalizedCode.length() > 50) {
            return error(
                    "Mã khuyến mãi không hợp lệ!",
                    originalTotal
            );
        }

        // 5. Tìm mã trong hệ thống
        Promotion promotion = promotionService
                .findAll(null)
                .stream()
                .filter(p -> p.getCode() != null)
                .filter(p -> p.getCode()
                        .equalsIgnoreCase(normalizedCode))
                .findFirst()
                .orElse(null);

        if (promotion == null) {
            return error(
                    "Mã khuyến mãi không tồn tại!",
                    originalTotal
            );
        }

        if (promotionUsage.hasUsed(userId, promotion.getId())) {
            return error("Bạn đã sử dụng mã khuyến mãi này rồi.", originalTotal);
        }

        // 6. Kiểm tra hiệu lực
        if (!promotion.isCurrentlyValid()) {
            return error(
                    "Mã khuyến mãi đã hết hạn hoặc bị tắt!",
                    originalTotal
            );
        }

        // 7. Kiểm tra giá trị đơn hàng tối thiểu
        BigDecimal minimumOrder = promotion.minimumOrderAmount();

        if (eligibleSubtotal.compareTo(minimumOrder) < 0) {

            return error(
                    "Đơn hàng phải đạt tối thiểu "
                            + formatMoney(minimumOrder),
                    originalTotal
            );
        }

        BigDecimal discount = promotion.calculateDiscount(eligibleSubtotal);
        BigDecimal total = subtotal
                .subtract(discount)
                .add(shipping);

        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", "Áp dụng mã khuyến mãi thành công!",
                "code", promotion.getCode(),
                "promotionType", promotion.getPromotionType(),
                "subtotal", subtotal,
                "shipping", shipping,
                "discount", discount,
                "total", total
        ));
    }

    // TRẢ THÔNG BÁO LỖI
    private ResponseEntity<Map<String, Object>> error(
            String message,
            BigDecimal total) {

        return ResponseEntity.ok(Map.of(
                "success", false,
                "message", message,
                "discount", BigDecimal.ZERO,
                "total", total
        ));
    }

    // ĐỊNH DẠNG TIỀN VNĐ
    private String formatMoney(BigDecimal amount) {

        NumberFormat formatter =
                NumberFormat.getNumberInstance(
                        Locale.forLanguageTag("vi-VN")
                );

        formatter.setMaximumFractionDigits(0);

        return formatter.format(amount) + "đ";
    }
}
