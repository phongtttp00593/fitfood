
package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.CartItemRepository;
import com.fitfood.auth.repository.CartRepository;
import com.fitfood.category.Cart;
import com.fitfood.category.CartItem;
import com.fitfood.promotion.Promotion;
import com.fitfood.promotion.PromotionService;
import com.fitfood.payment.VnpayService;
import com.fitfood.order.OrderConfirmationEmailService;
import com.fitfood.shipping.ShippingService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Xử lý nghiệp vụ phía Khách hàng cho:
 * 1) Đặt hàng từ giỏ hàng (POST /cart/checkout)
 * 2) Xem lịch sử & Theo dõi trạng thái đơn hàng (GET /tai-khoan/don-hang, GET /tai-khoan/don-hang/{id})
 * 3) Hủy đặt hàng khi đơn còn ở trạng thái "Chờ xác nhận" (POST /tai-khoan/don-hang/{id}/huy)
 */
@Controller
public class CustomerOrderController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.CampaignService campaigns;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.PromotionUsageService promotionUsage;
    @org.springframework.beans.factory.annotation.Autowired
    private LoyaltyService loyalty;
    @org.springframework.beans.factory.annotation.Autowired
    private RewardVoucherService rewardVouchers;

    @GetMapping("/tai-khoan/diem")
    public String points(@AuthenticationPrincipal UserDetails details,
                         @RequestParam(defaultValue = "0") int page, Model model) {
        AppUser user = getCurrentUser(details);
        if (user == null) {
            return "redirect:/dang-nhap";
        }
        int current = Math.max(0, page);
        var events = loyalty.history(user.getId(), current);
        model.addAttribute("balance", loyalty.balance(user.getId()));
        model.addAttribute("rank", loyalty.progress(user.getId()));
        model.addAttribute("events", events.stream().limit(20).toList());
        model.addAttribute("page", current);
        model.addAttribute("hasNext", events.size() > 20);
        return "member-points";
    }
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.combo.ComboService combos;
    @org.springframework.beans.factory.annotation.Autowired
    private ToppingStock toppingStock;
    @org.springframework.beans.factory.annotation.Autowired
    private VariantPricing pricing;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.combo.ComboCartService comboCart;

    private static final List<String> FILTER_STATUSES = List.of(
            "Chờ xác nhận", "Đang xử lý", "Đang giao", "Hoàn thành", "Đã hủy");
    private static final Set<String> VALID_FILTERS = Set.copyOf(FILTER_STATUSES);

    private final JdbcTemplate jdbc;
    private final AppUserRepository userRepository;
    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final PromotionService promotionService;
    private final VnpayService vnpayService;
    private final ShippingService shippingService;
    private final OrderConfirmationEmailService confirmationEmailService;

    public CustomerOrderController(
            JdbcTemplate jdbc,
            AppUserRepository userRepository,
            CartRepository cartRepository,
            CartItemRepository cartItemRepository,
            PromotionService promotionService,
            VnpayService vnpayService,
            ShippingService shippingService,
            OrderConfirmationEmailService confirmationEmailService) {
        this.jdbc = jdbc;
        this.userRepository = userRepository;
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.promotionService = promotionService;
        this.vnpayService = vnpayService;
        this.shippingService = shippingService;
        this.confirmationEmailService = confirmationEmailService;
        ensureCustomerHiddenColumn();
    }

    private void ensureCustomerHiddenColumn() {
        try {
            jdbc.execute("""
                IF COL_LENGTH(N'dbo.fitfood_orders', N'customer_hidden') IS NULL
                ALTER TABLE dbo.fitfood_orders
                    ADD customer_hidden BIT NOT NULL CONSTRAINT DF_ff_orders_customer_hidden DEFAULT (0);
                """);
        } catch (Exception ignored) {
            // Bỏ qua nếu không có quyền DDL; cột đã tồn tại sẵn trong script DB.
        }
    }

    private AppUser getCurrentUser(UserDetails userDetails) {
        if (userDetails == null) {
            return null;
        }
        return userRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
    }

    private Long pickNextAssignedStaffId() {
        List<Long> candidates = jdbc.query("""
            SELECT TOP 1 u.id
            FROM dbo.fitfood_users u
            LEFT JOIN dbo.fitfood_orders o
                ON o.assigned_staff_id = u.id
               AND o.status NOT IN (N'Hoàn thành', N'Đã hủy')
            WHERE u.role = N'EMPLOYEE'
              AND u.enabled = 1
            GROUP BY u.id
            ORDER BY COUNT(o.id) ASC,
                     (SELECT COUNT(*) FROM dbo.fitfood_orders o2 WHERE o2.assigned_staff_id = u.id) ASC,
                     u.id ASC
            """, (rs, rowNum) -> rs.getLong("id"));
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    /**
     * POST /cart/checkout
     * Tạo đơn hàng mới từ giỏ hàng hiện tại, lưu chi tiết món, tạo phiếu giao "Chờ giao",
     * lưu thông tin thanh toán, trừ tồn kho và làm trống giỏ hàng.
     */
    @PostMapping("/cart/checkout")
    @Transactional
    public String checkout(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam("receiverName") String receiverName,
            @RequestParam("receiverPhone") String receiverPhone,
            @RequestParam("deliveryAddress") String deliveryAddress,
            @RequestParam(required = false) BigDecimal displayedSubtotal,
            @RequestParam(value = "quotedShippingFee", required = false) BigDecimal quotedShippingFee,
            @RequestParam(value = "paymentMethod", defaultValue = "COD") String paymentMethod,
            @RequestParam(value = "promotionCode", required = false) String promotionCode,
            @RequestParam(value = "points", defaultValue = "0") long points,
            @RequestParam(value = "rewardTicket", required = false) Long rewardTicket,
            @RequestParam(value = "orderNote", required = false) String orderNote,
            @RequestParam(value = "selectedItemIds", required = false) List<Long> selectedItemIds,
            HttpServletRequest request,
            RedirectAttributes redirect) {

        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }
        if (promotionCode != null && !promotionCode.isBlank()) {
            if (RewardVoucher.conflictsWithPromotion(rewardTicket, promotionCode)) {
                redirect.addFlashAttribute("warningMessage", "Mỗi đơn chỉ dùng một voucher hoặc một mã khuyến mãi.");
                return "redirect:/cart";
            }
            promotionUsage.lockUser(user.getId());
        }
        if ("VNPAY".equalsIgnoreCase(paymentMethod) && !vnpayService.isConfigured()) {
            redirect.addFlashAttribute("warningMessage", "VNPAY Sandbox chưa được cấu hình. Hãy điền VNPAY_TMN_CODE và VNPAY_HASH_SECRET trước khi thử thanh toán.");
            return "redirect:/cart";
        }

        String name = receiverName == null ? "" : receiverName.strip();
        String phone = receiverPhone == null ? "" : receiverPhone.strip();
        String address = deliveryAddress == null ? "" : deliveryAddress.strip();
        String note = (orderNote == null || orderNote.isBlank()) ? null : orderNote.strip();

        if (name.isEmpty() || name.length() > 100
                || address.isEmpty() || address.length() > 255) {
            redirect.addFlashAttribute("warningMessage",
                    "Vui lòng nhập đầy đủ họ tên và địa chỉ nhận hàng hợp lệ.");
            return "redirect:/cart";
        }
        if (!phone.matches("[0-9]{10}")) {
            redirect.addFlashAttribute("warningMessage",
                    "Số điện thoại phải gồm đúng 10 chữ số (0-9).");
            return "redirect:/cart";
        }

        Cart cart = cartRepository.findByUserId(user.getId()).orElse(null);
        if (cart == null || cart.getItems() == null || cart.getItems().isEmpty()) {
            redirect.addFlashAttribute("warningMessage", "Giỏ hàng của bạn đang trống.");
            return "redirect:/cart";
        }

        for (CartItem item : cart.getItems()) {
            if (item.getComboId() == null && (item.getMealPlanName() == null || item.getMealPlanName().isBlank())) {
                if (item.getProduct() == null) {
                    redirect.addFlashAttribute("warningMessage", "Vui lòng xóa sản phẩm hết hàng khỏi giỏ hàng trước khi đặt hàng.");
                    return "redirect:/cart";
                }
                List<Integer> available = jdbc.queryForList("""
                    SELECT COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0)
                    FROM dbo.fitfood_products p
                    LEFT JOIN dbo.fitfood_inventory i ON i.product_id = p.id
                    WHERE p.id = ?
                    """, Integer.class, item.getProduct().getId());
                if (available.isEmpty() || available.get(0) <= 0) {
                    redirect.addFlashAttribute("warningMessage", "Vui lòng xóa sản phẩm hết hàng khỏi giỏ hàng trước khi đặt hàng.");
                    return "redirect:/cart";
                }
            }
        }

        if (selectedItemIds == null || selectedItemIds.isEmpty()) {
            redirect.addFlashAttribute("warningMessage", "Vui lòng chọn món để đặt hàng.");
            return "redirect:/cart";
        }
        Set<Long> selected = Set.copyOf(selectedItemIds);
        Set<String> selectedPlans = cart.getItems().stream()
                .filter(i -> selected.contains(i.getId()) && i.getMealPlanName() != null && !i.getMealPlanName().isBlank())
                .map(CartItem::getMealPlanName).collect(java.util.stream.Collectors.toSet());
        List<CartItem> items = cart.getItems().stream()
                .filter(i -> selected.contains(i.getId()) || (i.getMealPlanName() != null && selectedPlans.contains(i.getMealPlanName())))
                .toList();
        if (items.isEmpty() || items.stream().anyMatch(i -> i.getProduct() == null || !i.getProduct().isActive())) {
            redirect.addFlashAttribute("warningMessage", "Một món đã ngừng bán. Vui lòng kiểm tra lại giỏ hàng.");
            return "redirect:/cart";
        }
        if (items.stream().anyMatch(i -> i.getQuantity() > 50)) {
            redirect.addFlashAttribute("warningMessage", "Mỗi sản phẩm tối đa 50 phần. Nếu muốn đặt nhiều hơn, vui lòng liên hệ admin.");
            return "redirect:/cart";
        }
        if (CheckoutQuantityLimit.exceeded(items)) {
            redirect.addFlashAttribute("warningMessage", CheckoutQuantityLimit.MESSAGE);
            return "redirect:/cart";
        }
        String toppingWarning = toppingStock.warningForCart(items);
        if (toppingWarning != null) {
            redirect.addFlashAttribute("warningMessage", toppingWarning);
            return "redirect:/cart";
        }
        // Keep selected products locked until the order commits.
        for (Long productId : items.stream().map(i -> i.getProduct().getId()).distinct().sorted().toList()) {
            List<Integer> active = jdbc.queryForList("SELECT active FROM dbo.fitfood_products WITH (UPDLOCK, HOLDLOCK) WHERE id = ?", Integer.class, productId);
            if (active.isEmpty() || active.get(0) == 0) {
                redirect.addFlashAttribute("warningMessage", "Một món đã ngừng bán. Vui lòng kiểm tra lại giỏ hàng.");
                return "redirect:/cart";
            }
        }
        for (CartItem item : items) {
            if (item.getComboId() == null && (item.getMealPlanName() == null || item.getMealPlanName().isBlank())) {
                Integer available = jdbc.queryForObject("""
                    SELECT COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0)
                    FROM dbo.fitfood_products p
                    LEFT JOIN dbo.fitfood_inventory i ON i.product_id = p.id
                    WHERE p.id = ?
                    """, Integer.class, item.getProduct().getId());
                if (available == null || available <= 0) {
                    redirect.addFlashAttribute("warningMessage", "Sản phẩm tạm hết hàng. Vui lòng kiểm tra lại giỏ hàng.");
                    return "redirect:/cart";
                }
            }
        }
        BigDecimal subtotal = BigDecimal.ZERO;
        campaigns.priceItems(items);
        BigDecimal promotionSubtotal = BigDecimal.ZERO;
        for (CartItem item : items) {
            if (item.getQuantity() <= 0 || item.getUnitPrice() == null) {
                continue;
            }
            BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            subtotal = subtotal.add(lineTotal);
            if (item.getProduct() != null && item.getProduct().isActive()) {
                promotionSubtotal = promotionSubtotal.add(lineTotal);
            }
        }

        if (subtotal.signum() <= 0 && items.stream().noneMatch(i -> i.getComboId() != null)) {
            redirect.addFlashAttribute("warningMessage", "Giỏ hàng không có sản phẩm hợp lệ để đặt hàng.");
            return "redirect:/cart";
        }

        if (displayedSubtotal != null && displayedSubtotal.compareTo(subtotal) != 0) {
            redirect.addFlashAttribute("warningMessage", "Giá món đã thay đổi. Vui lòng kiểm tra lại giỏ hàng.");
            return "redirect:/cart";
        }
        Long promotionId = null;
        boolean freeShipping = false;
        BigDecimal discount = BigDecimal.ZERO;
        if (promotionCode != null && !promotionCode.isBlank()) {
            String normalizedCode = promotionCode.strip().toUpperCase(Locale.ROOT);
            Promotion promo = promotionService.findAll(null).stream()
                    .filter(p -> p.getCode() != null && p.getCode().equalsIgnoreCase(normalizedCode))
                    .findFirst()
                    .orElse(null);
            if (promo == null || !promo.isCurrentlyValid() || promotionSubtotal.signum() <= 0
                    || promotionSubtotal.compareTo(promo.minimumOrderAmount()) < 0) {
                redirect.addFlashAttribute("warningMessage",
                        "Mã khuyến mãi không còn áp dụng được. Vui lòng chọn lại mã trong giỏ hàng.");
                return "redirect:/cart";
            }
            if (promotionUsage.hasUsed(user.getId(), promo.getId())) {
                redirect.addFlashAttribute("warningMessage", "Bạn đã sử dụng mã khuyến mãi này rồi.");
                return "redirect:/cart";
            }
            discount = promo.calculateDiscount(promotionSubtotal);
            freeShipping = promo.isFreeShipping();
            promotionId = promo.getId();
        }

        BigDecimal deliveryFee;
        try {
            deliveryFee = (BigDecimal) shippingService.calculateByAddress(address).get("shippingFee");
        } catch (Exception ex) {
            redirect.addFlashAttribute("warningMessage", "Không thể xác nhận phí giao hàng. Vui lòng kiểm tra địa chỉ và thử lại.");
            return "redirect:/cart/checkout";
        }
        if (quotedShippingFee == null || deliveryFee.compareTo(quotedShippingFee) != 0) {
            redirect.addFlashAttribute("warningMessage", "Phí vận chuyển đã thay đổi. Vui lòng tính lại phí trước khi đặt hàng.");
            return "redirect:/cart/checkout";
        }
        if (freeShipping) deliveryFee = BigDecimal.ZERO;
        if (rewardTicket != null) {
            try {
                BigDecimal reward = rewardVouchers.quote(
                        user.getId(), rewardTicket, subtotal.subtract(discount));
                discount = discount.add(reward);
            } catch (IllegalArgumentException ex) {
                redirect.addFlashAttribute("warningMessage", ex.getMessage());
                return "redirect:/cart/checkout";
            }
        }
        if (points != 0) {
            BigDecimal remaining = subtotal.subtract(discount);
            points = LoyaltyService.pointsToApply(points, remaining);
            if (!loyalty.canRedeem(user.getId(), points, remaining)) {
                redirect.addFlashAttribute("warningMessage",
                        "Số điểm không hợp lệ hoặc vượt quá số dư. Vui lòng chọn lại.");
                return "redirect:/cart/checkout";
            }
            discount = discount.add(LoyaltyService.discount(points));
        }
        BigDecimal total = subtotal.subtract(discount).add(deliveryFee);

        final Long finalPromoId = promotionId;
        final Long assignedStaffId = pickNextAssignedStaffId();
        final BigDecimal finalSubtotal = subtotal;
        final BigDecimal finalDiscount = discount;
        final BigDecimal finalDeliveryFee = deliveryFee;
        final BigDecimal finalTotal = total;
        final String finalNote = note;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                INSERT INTO dbo.fitfood_orders
                    (user_id, assigned_staff_id, staff_assigned_at, promotion_id, placed_at,
                     subtotal, discount, delivery_fee, total, status, note)
                VALUES (?, ?, CASE WHEN CAST(? AS BIGINT) IS NOT NULL THEN SYSUTCDATETIME() END,
                        ?, SYSDATETIME(), ?, ?, ?, ?, N'Chờ xác nhận', ?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, user.getId());
            ps.setObject(2, assignedStaffId, java.sql.Types.BIGINT);
            ps.setObject(3, assignedStaffId, java.sql.Types.BIGINT);
            ps.setObject(4, finalPromoId, java.sql.Types.BIGINT);
            ps.setBigDecimal(5, finalSubtotal);
            ps.setBigDecimal(6, finalDiscount);
            ps.setBigDecimal(7, finalDeliveryFee);
            ps.setBigDecimal(8, finalTotal);
            ps.setString(9, finalNote);
            return ps;
        }, keyHolder);

        Number generatedId = keyHolder.getKey();
        if (generatedId == null) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            redirect.addFlashAttribute("warningMessage", "Không thể tạo đơn hàng. Vui lòng thử lại.");
            return "redirect:/cart";
        }
        long orderId = generatedId.longValue();
        if (finalPromoId != null && !"VNPAY".equalsIgnoreCase(paymentMethod)) {
            promotionUsage.recordUsage(user.getId(), finalPromoId, orderId);
        }
        if (rewardTicket != null) {
            rewardVouchers.apply(user.getId(), rewardTicket, orderId);
        }
        if (points > 0) {
            loyalty.redeem(user.getId(), orderId, points);
        }

        Map<Long,Integer> neededToppings = new java.util.TreeMap<>();
        for (CartItem item : items) {
            if (item.getProduct() == null || item.getQuantity() <= 0) {
                continue;
            }
            Long productId = item.getProduct().getId();
            int qty = item.getQuantity();
            BigDecimal unitPrice = item.getUnitPrice();
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(qty));

            if (item.getComboId() != null) {
                if (!combos.reserve(item, neededToppings)) {
                    org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                    redirect.addFlashAttribute("warningMessage", "Combo đã hết hạn, thiếu suất hoặc thay đổi giá. Hãy xóa và chọn lại combo.");
                    return "redirect:/cart";
                }
                jdbc.update("""
                    INSERT INTO dbo.fitfood_order_items
                        (order_id, product_id, product_name, quantity, unit_price, line_total, combo_id, combo_variant, variant_options)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, orderId, productId, item.getComboLabel(), qty, unitPrice, lineTotal, item.getComboId(), item.getVariantName(), item.getComboOptions());
                continue;
            }
            ToppingStock.addDish(neededToppings, item.getVariantOptions(), qty);
            String displayProductName;
            if (item.getMealPlanName() != null && !item.getMealPlanName().isBlank()) {
                displayProductName = "Gói ăn: " + item.getMealPlanName().strip();
            } else {
                displayProductName = item.getProduct().getName();
                if (item.getFoodNote() != null && !item.getFoodNote().isBlank()) {
                    String suffix = " (" + item.getFoodNote().strip() + ")";
                    if (displayProductName.length() + suffix.length() <= 150) {
                        displayProductName = displayProductName + suffix;
                    }
                }
            }
            if (displayProductName.length() > 150) {
                displayProductName = displayProductName.substring(0, 150);
            }

            jdbc.update("""
                INSERT INTO dbo.fitfood_order_items
                    (order_id, product_id, product_name, quantity, unit_price, line_total, combo_variant, variant_options)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, orderId, productId, displayProductName, qty, unitPrice, lineTotal,
                    item.getVariantName(), item.getVariantOptions());

            if (item.getMealPlanName() == null || item.getMealPlanName().isBlank()) {
                if (jdbc.update("""
                    UPDATE dbo.fitfood_products SET stock = stock - ?
                    WHERE id = ? AND stock >= ?
                    """, qty, productId, qty) != 1) {
                    org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                    redirect.addFlashAttribute("warningMessage", "Không đủ món trong kho cho đơn hàng.");
                    return "redirect:/cart";
                }
            }
        }

        try {
            toppingStock.reserve(orderId, neededToppings);
        } catch (IllegalArgumentException shortage) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            redirect.addFlashAttribute("warningMessage", shortage.getMessage());
            return "redirect:/cart";
        }

        jdbc.update("""
            INSERT INTO dbo.fitfood_deliveries
                (order_id, receiver_name, receiver_phone, delivery_address, status, note)
            VALUES (?, ?, ?, ?, N'Chờ giao', ?)
            """, orderId, name, phone, address, finalNote);

        boolean isVnpay = "VNPAY".equalsIgnoreCase(paymentMethod);
        String normalizedPaymentMethod = isVnpay
                ? "VNPAY" : "Thanh toán khi nhận hàng (COD)";
        String vnpayTxnRef = isVnpay ? orderId + "_" + System.currentTimeMillis() : null;
        jdbc.update("""
            INSERT INTO dbo.fitfood_payments
                (order_id, payment_method, amount, status, transaction_code)
            VALUES (?, ?, ?, N'Chưa thanh toán', ?)
            """, orderId, normalizedPaymentMethod, finalTotal, vnpayTxnRef);

        jdbc.update("""
            IF EXISTS (SELECT 1 FROM dbo.fitfood_customer_profiles WHERE user_id = ?)
            BEGIN
                UPDATE dbo.fitfood_customer_profiles
                SET phone = COALESCE(NULLIF(phone, ''), ?),
                    address = COALESCE(NULLIF(address, N''), ?)
                WHERE user_id = ?;
            END
            ELSE
            BEGIN
                INSERT INTO dbo.fitfood_customer_profiles (user_id, phone, address)
                VALUES (?, ?, ?);
            END
            """, user.getId(), phone, address, user.getId(), user.getId(), phone, address);

        // Giữ nguyên giỏ hàng khi chuyển sang VNPAY để khách có thể quay lại
        // form checkout nếu hủy thanh toán trên cổng Sandbox.
        if (!isVnpay) {
            for (CartItem item : items) {
                jdbc.update("DELETE FROM dbo.fitfood_cart_items WHERE cart_id = ? AND id = ?", cart.getId(), item.getId());
            }
        }

        if (isVnpay) {
            try {
                String paymentUrl = vnpayService.createPaymentUrl(vnpayTxnRef, finalTotal, request);
                return "redirect:" + paymentUrl;
            } catch (RuntimeException ex) {
                org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                redirect.addFlashAttribute("warningMessage", "Không thể khởi tạo thanh toán VNPAY: " + ex.getMessage());
                return "redirect:/cart?recheckout=1";
            }
        }
        confirmationEmailService.schedule(orderId);
        redirect.addFlashAttribute("orderSuccess",
                "Đặt hàng thành công! Mã đơn hàng của bạn là #" + orderId + ".");
        return "redirect:/tai-khoan/don-hang/" + orderId;
    }

    /**
     * GET /tai-khoan/don-hang
     * Danh sách lịch sử đơn hàng & theo dõi trạng thái đơn hàng của khách hàng.
     */
    @GetMapping("/tai-khoan/don-hang")
    public String myOrders(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(defaultValue = "all") String status,
            Model model) {

        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        String normalizedFilter = VALID_FILTERS.contains(status) ? status : "all";

        List<Object> params = new ArrayList<>();
        params.add(user.getId());

        StringBuilder sql = new StringBuilder("""
            SELECT o.id, o.placed_at, o.subtotal, o.discount, o.delivery_fee, o.total,
                   o.status, o.note,
                   d.receiver_name, d.receiver_phone, d.delivery_address,
                   d.status AS delivery_status, d.sent_at, d.delivered_at,
                   d.ghn_order_code, d.ghn_expected_delivery,
                   pm.payment_method, pm.status AS payment_status,
                   pr.code AS promotion_code,
                   (SELECT COUNT(*) FROM dbo.fitfood_invoices i WHERE i.order_id = o.id) AS invoice_count
            FROM dbo.fitfood_orders o
            LEFT JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
            OUTER APPLY (
                SELECT TOP 1 p.payment_method, p.status
                FROM dbo.fitfood_payments p
                WHERE p.order_id = o.id
                ORDER BY p.id DESC
            ) pm
            LEFT JOIN dbo.fitfood_promotions pr ON pr.id = o.promotion_id
            WHERE o.user_id = ?
              AND COALESCE(o.customer_hidden, 0) = 0
            """);

        if (!"all".equals(normalizedFilter)) {
            sql.append(" AND o.status = ?");
            params.add(normalizedFilter);
        }
        sql.append(" ORDER BY o.placed_at DESC, o.id DESC");

        List<CustomerOrderView> orders = jdbc.query(sql.toString(), (rs, rowNum) -> {
            long orderId = rs.getLong("id");
            Timestamp placedAt = rs.getTimestamp("placed_at");
            Timestamp sentAt = rs.getTimestamp("sent_at");
            Timestamp deliveredAt = rs.getTimestamp("delivered_at");
            String orderStatus = rs.getString("status");
            String deliveryStatus = rs.getString("delivery_status");
            String paymentStatus = rs.getString("payment_status");
            int invoiceCount = rs.getInt("invoice_count");

            boolean canCancel = isCancellable(orderStatus, deliveryStatus, paymentStatus, invoiceCount);
            int stepIndex = computeStepIndex(orderStatus);

            List<OrderItemView> items = jdbc.query("""
                SELECT id, product_id, CONCAT(product_name, N' · ' + combo_variant) product_name, quantity, unit_price, line_total
                FROM dbo.fitfood_order_items
                WHERE order_id = ?
                ORDER BY id
                """, (itemRs, idx) -> new OrderItemView(
                    itemRs.getLong("id"),
                    itemRs.getLong("product_id"),
                    itemRs.getString("product_name"),
                    itemRs.getInt("quantity"),
                    itemRs.getBigDecimal("unit_price"),
                    itemRs.getBigDecimal("line_total")
            ), orderId);

            return new CustomerOrderView(
                    orderId,
                    placedAt == null ? null : placedAt.toLocalDateTime(),
                    rs.getBigDecimal("subtotal"),
                    rs.getBigDecimal("discount"),
                    rs.getBigDecimal("delivery_fee"),
                    rs.getBigDecimal("total"),
                    orderStatus,
                    rs.getString("note"),
                    rs.getString("receiver_name"),
                    rs.getString("receiver_phone"),
                    rs.getString("delivery_address"),
                    deliveryStatus == null ? "Chờ giao" : deliveryStatus,
                    sentAt == null ? null : sentAt.toLocalDateTime(),
                    deliveredAt == null ? null : deliveredAt.toLocalDateTime(),
                    rs.getString("payment_method") == null ? "Thanh toán khi nhận hàng (COD)" : rs.getString("payment_method"),
                    paymentStatus == null ? "Chưa thanh toán" : paymentStatus,
                    rs.getString("promotion_code"),
                    stepIndex,
                    canCancel,
                    items
            );
        }, params.toArray());

        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("all", 0);
        for (String s : FILTER_STATUSES) {
            counts.put(s, 0);
        }
        jdbc.query("""
            SELECT status, COUNT(*) AS cnt
            FROM dbo.fitfood_orders
            WHERE user_id = ?
              AND COALESCE(customer_hidden, 0) = 0
            GROUP BY status
            """, rs -> {
            String st = rs.getString("status");
            int cnt = rs.getInt("cnt");
            counts.put("all", counts.getOrDefault("all", 0) + cnt);
            if (st != null && counts.containsKey(st)) {
                counts.put(st, cnt);
            }
        }, user.getId());

        model.addAttribute("orders", orders);
        model.addAttribute("selectedStatus", normalizedFilter);
        model.addAttribute("filterStatuses", FILTER_STATUSES);
        model.addAttribute("statusCounts", counts);
        return "my-orders";
    }

    /**
     * GET /tai-khoan/don-hang/{id}
     * Xem chi tiết tiến trình & trạng thái của 1 đơn hàng cụ thể.
     */
    @GetMapping("/tai-khoan/don-hang/{id}")
    public String orderTrackingDetail(
            @PathVariable("id") long orderId,
            @AuthenticationPrincipal UserDetails userDetails,
            RedirectAttributes redirect,
            Model model) {

        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        List<CustomerOrderView> matches = jdbc.query("""
            SELECT o.id, o.placed_at, o.subtotal, o.discount, o.delivery_fee, o.total,
                   o.status, o.note,
                   d.receiver_name, d.receiver_phone, d.delivery_address,
                   d.status AS delivery_status, d.sent_at, d.delivered_at,
                   d.ghn_order_code, d.ghn_expected_delivery,
                   pm.payment_method, pm.status AS payment_status,
                   pr.code AS promotion_code,
                   (SELECT COUNT(*) FROM dbo.fitfood_invoices i WHERE i.order_id = o.id) AS invoice_count
            FROM dbo.fitfood_orders o
            LEFT JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
            OUTER APPLY (
                SELECT TOP 1 p.payment_method, p.status
                FROM dbo.fitfood_payments p
                WHERE p.order_id = o.id
                ORDER BY p.id DESC
            ) pm
            LEFT JOIN dbo.fitfood_promotions pr ON pr.id = o.promotion_id
            WHERE o.id = ? AND o.user_id = ?
            """, (rs, rowNum) -> {
            Timestamp placedAt = rs.getTimestamp("placed_at");
            Timestamp sentAt = rs.getTimestamp("sent_at");
            Timestamp deliveredAt = rs.getTimestamp("delivered_at");
            String orderStatus = rs.getString("status");
            String deliveryStatus = rs.getString("delivery_status");
            String paymentStatus = rs.getString("payment_status");
            int invoiceCount = rs.getInt("invoice_count");

            boolean canCancel = isCancellable(orderStatus, deliveryStatus, paymentStatus, invoiceCount);
            int stepIndex = computeStepIndex(orderStatus);

            List<OrderItemView> items = jdbc.query("""
                SELECT id, product_id, CONCAT(product_name, N' · ' + combo_variant) product_name, quantity, unit_price, line_total
                FROM dbo.fitfood_order_items
                WHERE order_id = ?
                ORDER BY id
                """, (itemRs, idx) -> new OrderItemView(
                    itemRs.getLong("id"),
                    itemRs.getLong("product_id"),
                    itemRs.getString("product_name"),
                    itemRs.getInt("quantity"),
                    itemRs.getBigDecimal("unit_price"),
                    itemRs.getBigDecimal("line_total")
            ), orderId);

            return new CustomerOrderView(
                    orderId,
                    placedAt == null ? null : placedAt.toLocalDateTime(),
                    rs.getBigDecimal("subtotal"),
                    rs.getBigDecimal("discount"),
                    rs.getBigDecimal("delivery_fee"),
                    rs.getBigDecimal("total"),
                    orderStatus,
                    rs.getString("note"),
                    rs.getString("receiver_name"),
                    rs.getString("receiver_phone"),
                    rs.getString("delivery_address"),
                    deliveryStatus == null ? "Chờ giao" : deliveryStatus,
                    sentAt == null ? null : sentAt.toLocalDateTime(),
                    deliveredAt == null ? null : deliveredAt.toLocalDateTime(),
                    rs.getString("payment_method") == null ? "Thanh toán khi nhận hàng (COD)" : rs.getString("payment_method"),
                    paymentStatus == null ? "Chưa thanh toán" : paymentStatus,
                    rs.getString("promotion_code"),
                    stepIndex,
                    canCancel,
                    items
            );
        }, orderId, user.getId());

        if (matches.isEmpty()) {
            redirect.addFlashAttribute("orderError", "Không tìm thấy đơn hàng #" + orderId + ".");
            return "redirect:/tai-khoan/don-hang";
        }

        var ghnRows = jdbc.queryForList("""
            SELECT ghn_order_code, ghn_expected_delivery
            FROM dbo.fitfood_deliveries
            WHERE order_id = ?
            """, orderId);
        if (!ghnRows.isEmpty()) {
            model.addAttribute("ghnOrderCode", ghnRows.get(0).get("ghn_order_code"));
            Timestamp ghnExp = (Timestamp) ghnRows.get(0).get("ghn_expected_delivery");
            model.addAttribute("ghnExpectedDelivery", ghnExp == null ? null : ghnExp.toLocalDateTime());
        }

        model.addAttribute("order", matches.get(0));
        return "order-tracking";
    }

    @GetMapping("/api/customer/orders/status-snapshot")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<Map<String, Object>> orderStatusSnapshot(@AuthenticationPrincipal UserDetails userDetails) {
        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return List.of();
        }
        return jdbc.queryForList("""
            SELECT TOP 25 o.id,
                   o.status,
                   COALESCE(d.status, N'Chờ giao') AS delivery_status,
                   d.ghn_order_code
            FROM dbo.fitfood_orders o
            LEFT JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
            WHERE o.user_id = ?
            ORDER BY o.id DESC
            """, user.getId());
    }

    @PostMapping("/tai-khoan/don-hang/{id}/mua-lai")
    @Transactional
    public String reorder(
            @PathVariable("id") long orderId,
            @AuthenticationPrincipal UserDetails userDetails,
            RedirectAttributes redirect) {
        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }
        Integer owns = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dbo.fitfood_orders WHERE id = ? AND user_id = ?",
                Integer.class, orderId, user.getId());
        if (owns == null || owns == 0) {
            redirect.addFlashAttribute("orderError", "Không tìm thấy đơn hàng #" + orderId + ".");
            return "redirect:/tai-khoan/don-hang";
        }
        List<Map<String, Object>> orderItems = jdbc.queryForList("""
            SELECT oi.product_id, oi.quantity, oi.unit_price, oi.combo_id, oi.combo_variant, oi.variant_options,
                   p.active, COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0) AS avail_stock,
                   p.price AS current_price
            FROM dbo.fitfood_order_items oi
            JOIN dbo.fitfood_products p ON p.id = oi.product_id
            LEFT JOIN dbo.fitfood_inventory i ON i.product_id = p.id
            WHERE oi.order_id = ?
            ORDER BY oi.id
            """, orderId);
        if (orderItems.isEmpty()) {
            redirect.addFlashAttribute("orderError", "Đơn hàng không có món để đặt lại.");
            return "redirect:/tai-khoan/don-hang";
        }

        Cart cart = cartRepository.findByUserId(user.getId()).orElseGet(() -> {
            Cart c = new Cart();
            c.setUser(user);
            return cartRepository.save(c);
        });

        int addedCount = 0;
        for (Map<String, Object> row : orderItems) {
            if (row.get("combo_id") instanceof Number comboId) {
                String ids = (String) row.get("variant_options");
                if (ids == null) continue;
                try {
                    comboCart.add(user, comboId.longValue(), ((Number) row.get("quantity")).intValue(),
                            com.fitfood.combo.ComboService.optionIds(ids));
                    addedCount++;
                } catch (IllegalArgumentException unavailable) {
                    // Combo hoặc tùy chọn trong đơn cũ không còn bán.
                }
                continue;
            }
            boolean active = Boolean.TRUE.equals(row.get("active")) || Integer.valueOf(1).equals(row.get("active"));
            int avail = ((Number) row.get("avail_stock")).intValue();
            if (!active || avail <= 0) continue;

            long productId = ((Number) row.get("product_id")).longValue();
            int qty = Math.min(((Number) row.get("quantity")).intValue(), Math.min(avail, 50));
            if (qty <= 0) continue;

            BigDecimal price = (BigDecimal) row.get("current_price");
            String variantName = (String) row.get("combo_variant");
            String options = (String) row.get("variant_options");
            Long calories = null;
            if (options != null) {
                try {
                    var selection = pricing.resolve(productId, options);
                    price = price.add(selection.extraPrice());
                    if (price.signum() < 0) continue;
                    variantName = selection.name();
                    options = selection.options();
                    calories = selection.calories();
                } catch (IllegalArgumentException unavailable) {
                    continue;
                }
            }

            Integer existing = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_cart_items
                WHERE cart_id = ? AND product_id = ? AND combo_id IS NULL
                  AND COALESCE(variant_name, N'') = COALESCE(?, N'')
                  AND COALESCE(variant_options, '') = COALESCE(?, '')
                """, Integer.class, cart.getId(), productId, variantName, options);
            if (existing != null && existing > 0) {
                jdbc.update("""
                    UPDATE dbo.fitfood_cart_items
                    SET quantity = CASE WHEN quantity >= 50 THEN quantity
                        WHEN quantity + ? > 50 THEN 50 ELSE quantity + ? END,
                        unit_price = ?, extra_calories = ?
                    WHERE cart_id = ? AND product_id = ? AND combo_id IS NULL
                      AND COALESCE(variant_name, N'') = COALESCE(?, N'')
                      AND COALESCE(variant_options, '') = COALESCE(?, '')
                    """, qty, qty, price, calories, cart.getId(), productId, variantName, options);
            } else {
                jdbc.update("""
                    INSERT INTO dbo.fitfood_cart_items (cart_id, product_id, quantity, unit_price, variant_name, variant_options, extra_calories)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, cart.getId(), productId, qty, price, variantName, options, calories);
            }
            addedCount++;
        }

        if (addedCount == 0) {
            redirect.addFlashAttribute("orderError", "Các món trong đơn #" + orderId + " hiện không còn đủ món hoặc tùy chọn để mua lại.");
            return "redirect:/tai-khoan/don-hang";
        }
        redirect.addFlashAttribute("cartSuccess", "Đã thêm " + addedCount + " món từ đơn #" + orderId + " vào giỏ hàng.");
        return "redirect:/cart";
    }

    /**
     * Khách ẩn mềm (soft-delete) một đơn hàng ĐÃ HỦY khỏi lịch sử hiển thị của mình.
     *  - Chỉ chủ đơn mới ẩn được, và chỉ khi trạng thái là "Đã hủy".
     *  - Dữ liệu đơn hàng, thanh toán, hóa đơn và giao hàng được giữ nguyên để đối soát tài chính.
     */
    @PostMapping("/tai-khoan/don-hang/{id}/xoa")
    @Transactional
    public String deleteCancelledOrder(
            @PathVariable("id") long orderId,
            @AuthenticationPrincipal UserDetails userDetails,
            RedirectAttributes redirect) {

        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        List<String> statuses = jdbc.query("""
            SELECT o.status
            FROM dbo.fitfood_orders o WITH (UPDLOCK, HOLDLOCK)
            WHERE o.id = ? AND o.user_id = ? AND COALESCE(o.customer_hidden, 0) = 0
            """, (rs, rowNum) -> rs.getString("status"), orderId, user.getId());

        if (statuses.isEmpty()) {
            redirect.addFlashAttribute("orderError", "Không tìm thấy đơn hàng cần xóa.");
            return "redirect:/tai-khoan/don-hang";
        }

        if (!"Đã hủy".equalsIgnoreCase(statuses.get(0))) {
            redirect.addFlashAttribute("orderError",
                    "Chỉ xóa được đơn hàng đã hủy. Hãy hủy đơn trước nếu bạn không muốn nhận nữa.");
            return "redirect:/tai-khoan/don-hang";
        }

        jdbc.update("""
            UPDATE dbo.fitfood_orders
            SET customer_hidden = 1
            WHERE id = ? AND user_id = ?
            """, orderId, user.getId());

        redirect.addFlashAttribute("orderSuccess", "Đã ẩn đơn hàng #" + orderId + " khỏi lịch sử.");
        return "redirect:/tai-khoan/don-hang";
    }

    /**
     * POST /tai-khoan/don-hang/{id}/huy
     * Khách hàng hủy đặt hàng.
     * Chỉ cho phép khi:
     *  - Đơn hàng thuộc về khách đang đăng nhập
     *  - Trạng thái đơn đang là "Chờ xác nhận"
     *  - Phiếu giao chưa ở trạng thái "Đang giao" / "Đã giao"
     *  - Đơn chưa thanh toán và chưa xuất hóa đơn
     * Khi hủy:
     *  - Cập nhật trạng thái đơn -> "Đã hủy" kèm lý do hủy
     *  - Hoàn lại tồn kho (stock) cho các sản phẩm trong đơn
     *  - Xóa phiếu giao "Chờ giao" (để không còn trong danh sách chờ giao của Admin)
     */
    @PostMapping("/tai-khoan/don-hang/{id}/huy")
    @Transactional
    public String cancelOrder(
            @PathVariable("id") long orderId,
            @RequestParam(value = "cancelReason", required = false) String cancelReason,
            @RequestParam(value = "reason", required = false) String fallbackReason,
            @RequestParam(value = "returnTo", defaultValue = "detail") String returnTo,
            @AuthenticationPrincipal UserDetails userDetails,
            RedirectAttributes redirect) {

        AppUser user = getCurrentUser(userDetails);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        List<CancelCheckRow> checks = jdbc.query("""
            SELECT o.status, o.note,
                   (SELECT TOP 1 d.status FROM dbo.fitfood_deliveries d WHERE d.order_id = o.id) AS delivery_status,
                   (SELECT COUNT(*) FROM dbo.fitfood_payments p WHERE p.order_id = o.id AND p.status = N'Đã thanh toán') AS paid_count,
                   (SELECT COUNT(*) FROM dbo.fitfood_invoices i WHERE i.order_id = o.id) AS invoice_count
            FROM dbo.fitfood_orders o WITH (UPDLOCK, HOLDLOCK)
            WHERE o.id = ? AND o.user_id = ?
            """, (rs, rowNum) -> new CancelCheckRow(
                rs.getString("status"),
                rs.getString("note"),
                rs.getString("delivery_status"),
                rs.getInt("paid_count"),
                rs.getInt("invoice_count")
        ), orderId, user.getId());

        String targetUrl = "list".equalsIgnoreCase(returnTo)
                ? "redirect:/tai-khoan/don-hang"
                : "redirect:/tai-khoan/don-hang/" + orderId;

        if (checks.isEmpty()) {
            redirect.addFlashAttribute("orderError", "Không tìm thấy đơn hàng cần hủy.");
            return "redirect:/tai-khoan/don-hang";
        }

        CancelCheckRow check = checks.get(0);
        if ("Đã hủy".equalsIgnoreCase(check.status())) {
            redirect.addFlashAttribute("orderError", "Đơn hàng #" + orderId + " đã được hủy trước đó.");
            return targetUrl;
        }
        if (!"Chờ xác nhận".equals(check.status())) {
            redirect.addFlashAttribute("orderError",
                    "Không thể hủy: Đơn hàng #" + orderId + " đang ở trạng thái \"" + check.status()
                            + "\" (bếp đang chuẩn bị hoặc đang giao).");
            return targetUrl;
        }
        if (check.deliveryStatus() != null
                && ("Đang giao".equals(check.deliveryStatus()) || "Đã giao".equals(check.deliveryStatus()))) {
            redirect.addFlashAttribute("orderError",
                    "Không thể hủy: Đơn hàng #" + orderId + " đã được bàn giao cho đơn vị vận chuyển.");
            return targetUrl;
        }
        if (check.paidCount() > 0 || check.invoiceCount() > 0) {
            redirect.addFlashAttribute("orderError",
                    "Không thể tự hủy đơn đã thanh toán hoặc đã xuất hóa đơn. Vui lòng liên hệ Chat hỗ trợ.");
            return targetUrl;
        }

        String effectiveReason = (cancelReason != null && !cancelReason.isBlank())
                ? cancelReason
                : fallbackReason;
        String reason = (effectiveReason == null || effectiveReason.isBlank())
                ? "Khách hàng yêu cầu hủy đơn"
                : "Lý do hủy: " + effectiveReason.strip();
        String updatedNote = (check.note() == null || check.note().isBlank())
                ? reason
                : check.note() + " | " + reason;
        if (updatedNote.length() > 500) {
            updatedNote = updatedNote.substring(0, 500);
        }

        jdbc.update("""
            UPDATE dbo.fitfood_orders
            SET status = N'Đã hủy', note = ?
            WHERE id = ? AND user_id = ?
            """, updatedNote, orderId, user.getId());

        promotionUsage.releaseForOrder(orderId);
        combos.release(orderId);
        toppingStock.release(orderId);
        List<Map<String, Object>> orderItems = jdbc.queryForList("""
            SELECT product_id, quantity, product_name
            FROM dbo.fitfood_order_items
            WHERE order_id = ? AND combo_id IS NULL
            """, orderId);
        for (Map<String, Object> item : orderItems) {
            Long productId = ((Number) item.get("product_id")).longValue();
            int qty = ((Number) item.get("quantity")).intValue();
            String productName = (String) item.get("product_name");
            if (productName == null || !productName.startsWith("Gói ăn:")) {
                jdbc.update("""
                    UPDATE dbo.fitfood_products
                    SET stock = COALESCE(stock, 0) + ?
                    WHERE id = ?
                    """, qty, productId);
            }
        }

        jdbc.update("""
            DELETE FROM dbo.fitfood_deliveries
            WHERE order_id = ? AND status = N'Chờ giao'
            """, orderId);

        redirect.addFlashAttribute("orderSuccess",
                "Đã hủy đơn hàng #" + orderId + " thành công.");
        return targetUrl;
    }

    private static boolean isCancellable(
            String orderStatus,
            String deliveryStatus,
            String paymentStatus,
            int invoiceCount) {
        if (!"Chờ xác nhận".equals(orderStatus)) {
            return false;
        }
        if ("Đang giao".equals(deliveryStatus) || "Đã giao".equals(deliveryStatus)) {
            return false;
        }
        if ("Đã thanh toán".equals(paymentStatus)) {
            return false;
        }
        return invoiceCount == 0;
    }

    private static int computeStepIndex(String orderStatus) {
        if (orderStatus == null) {
            return 1;
        }
        return switch (orderStatus) {
            case "Chờ xác nhận" -> 1;
            case "Đang xử lý" -> 2;
            case "Đang giao" -> 3;
            case "Hoàn thành" -> 4;
            case "Đã hủy" -> -1;
            default -> 1;
        };
    }

    private record CancelCheckRow(
            String status,
            String note,
            String deliveryStatus,
            int paidCount,
            int invoiceCount) {
    }

    public record OrderItemView(
            long id,
            long productId,
            String productName,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal) {
    }

    public record CustomerOrderView(
            long id,
            LocalDateTime placedAt,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal deliveryFee,
            BigDecimal total,
            String status,
            String note,
            String receiverName,
            String receiverPhone,
            String deliveryAddress,
            String deliveryStatus,
            LocalDateTime sentAt,
            LocalDateTime deliveredAt,
            String paymentMethod,
            String paymentStatus,
            String promotionCode,
            int stepIndex,
            boolean canCancel,
            List<OrderItemView> items) {

        public String code() {
            return "#" + id;
        }

        public int progressStep() {
            return Math.max(stepIndex, 0);
        }

        public String cancelDisabledReason() {
            if ("Đã hủy".equals(status)) {
                return "Đơn hàng đã bị hủy.";
            }
            if ("Đã thanh toán".equals(paymentStatus)) {
                return "Đơn hàng đã thanh toán nên không thể hủy trực tuyến. Vui lòng liên hệ Chat hỗ trợ.";
            }
            return "Đơn hàng đang ở trạng thái \"" + status + "\" nên không thể hủy trực tuyến.";
        }

        public String transactionCode() {
            return null;
        }

        public LocalDateTime paidAt() {
            return null;
        }
    }
}
