package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.CartItemRepository;
import com.fitfood.auth.repository.CartRepository;
import com.fitfood.category.Cart;
import com.fitfood.category.CartItem;
import com.fitfood.category.Product;
import com.fitfood.category.ProductRepository;
import com.fitfood.promotion.Promotion;
import com.fitfood.promotion.PromotionService;
import com.fitfood.shipping.ShippingService;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Controller
@RequestMapping("/cart")
public class CartController {
    @Autowired
    private ShippingService shippingService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.CampaignService campaigns;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.PromotionUsageService promotionUsage;
    @Autowired
    private LoyaltyService loyalty;
    @Autowired
    private RewardVoucherService rewardVouchers;
    @Autowired
    private com.fitfood.combo.ComboService combos;

    private static final int MAX_ADD_TO_CART_QUANTITY = 50;
    private static final int MAX_CART_ITEM_QUANTITY = 50;
    private static final String ADD_LIMIT_MESSAGE = "Mỗi lần chỉ được thêm tối đa 50 sản phẩm.";
    private static final String CART_LIMIT_MESSAGE =
            "Mỗi sản phẩm tối đa 50 phần. Nếu muốn đặt nhiều hơn, vui lòng liên hệ admin.";

    @Autowired
    private CartRepository cartRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private VariantPricing pricing;
    @Autowired
    private ToppingStock toppingStock;

    @Autowired
    private PromotionService promotionService;

    @PostConstruct
    public void ensureCartItemsSchema() {
        try {
            jdbc.execute("""
                IF EXISTS (
                    SELECT 1 FROM sys.key_constraints
                    WHERE name = 'UQ_ff_cartitem_product'
                      AND parent_object_id = OBJECT_ID(N'dbo.fitfood_cart_items')
                )
                BEGIN
                    ALTER TABLE dbo.fitfood_cart_items DROP CONSTRAINT UQ_ff_cartitem_product;
                END
                """);
            jdbc.execute("""
                IF EXISTS (
                    SELECT 1 FROM sys.columns c
                    JOIN sys.types t ON c.user_type_id = t.user_type_id
                    WHERE c.object_id = OBJECT_ID(N'dbo.fitfood_cart_items')
                      AND c.name = 'meal_plan_name'
                      AND t.name <> 'nvarchar'
                )
                BEGIN
                    ALTER TABLE dbo.fitfood_cart_items ALTER COLUMN meal_plan_name NVARCHAR(180) NULL;
                END
                """);
            jdbc.execute("""
                IF NOT EXISTS (
                    SELECT 1 FROM sys.columns c
                    WHERE c.object_id = OBJECT_ID(N'dbo.fitfood_cart_items')
                      AND c.name = 'variant_name'
                )
                BEGIN
                    ALTER TABLE dbo.fitfood_cart_items ADD variant_name NVARCHAR(200) NULL;
                END
                """);
        } catch (Exception ignored) {
        }
    }

    @GetMapping
    public String viewCart(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(defaultValue = "0") String recheckout,
            Model model) {

        if ("1".equals(recheckout)) {
            return "redirect:/cart/checkout?paymentError=1";
        }

        return loadCartPage(userDetails, model, false, null, null);
    }

    @GetMapping("/topping-warning")
    @ResponseBody
    public Map<String, String> toppingWarning(@AuthenticationPrincipal UserDetails userDetails,
                                             @RequestParam String selectedIds) {
        if (userDetails == null) return Map.of();
        var ids = parseSelectedItemIds(selectedIds);
        if (ids.isEmpty()) return Map.of();
        var items = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername())
                .flatMap(user -> cartRepository.findByUserId(user.getId()))
                .map(cart -> cart.getItems().stream().filter(item -> ids.contains(item.getId())).toList())
                .orElse(List.of());
        String warning = toppingStock.warningForCart(items);
        return warning == null ? Map.of() : Map.of("warningMessage", warning);
    }

    @GetMapping("/checkout")
    public String viewCheckout(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(value = "selectedIds", required = false) String selectedIds,
            @RequestParam(value = "rewardTicket", required = false) Long rewardTicket,
            @RequestParam(value = "promo", required = false) String promo,
            Model model, RedirectAttributes redirect) {

        if (RewardVoucher.conflictsWithPromotion(rewardTicket, promo)) {
            redirect.addFlashAttribute("warningMessage", "Mỗi đơn chỉ dùng một voucher hoặc một mã khuyến mãi.");
            return "redirect:/cart";
        }
        return loadCartPage(userDetails, model, true, selectedIds, redirect);
    }

    private Set<Long> parseSelectedItemIds(String selectedIds) {
        Set<Long> ids = new LinkedHashSet<>();
        if (selectedIds == null || selectedIds.isBlank()) {
            return ids;
        }
        for (String raw : selectedIds.split(",")) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            try {
                ids.add(Long.parseLong(trimmed));
            } catch (NumberFormatException ignored) {
            }
        }
        return ids;
    }

    private String loadCartPage(
            UserDetails userDetails,
            Model model,
            boolean checkoutPage,
            String selectedIdsParam, RedirectAttributes redirect) {
        if (userDetails == null) {
            return "redirect:/dang-nhap";
        }
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        Cart cart = cartRepository.findByUserId(user.getId()).orElse(null);
        if (cart != null) campaigns.priceItems(cart.getItems());
        model.addAttribute("cart", cart);

        Set<Long> requestedSelectedIds = checkoutPage ? parseSelectedItemIds(selectedIdsParam) : Set.of();
        boolean filterBySelection = checkoutPage && !requestedSelectedIds.isEmpty();

        // Map mealPlanName -> danh sách itemId trong cùng gói để lọc đồng bộ khi thanh toán
        Map<String, List<Long>> planItemIdsByName = new LinkedHashMap<>();
        if (cart != null && cart.getItems() != null) {
            for (CartItem item : cart.getItems()) {
                String planName = item.getMealPlanName();
                if (planName != null && !planName.isBlank()) {
                    planItemIdsByName.computeIfAbsent(planName, k -> new ArrayList<>()).add(item.getId());
                }
            }
        }

        Set<Long> effectiveSelectedIds = new LinkedHashSet<>();
        if (filterBySelection && cart != null && cart.getItems() != null) {
            for (CartItem item : cart.getItems()) {
                if (requestedSelectedIds.contains(item.getId())) {
                    effectiveSelectedIds.add(item.getId());
                    String planName = item.getMealPlanName();
                    if (planName != null && !planName.isBlank()) {
                        effectiveSelectedIds.addAll(planItemIdsByName.getOrDefault(planName, List.of()));
                    }
                }
            }
        }

        List<CartItem> regularCartItems = new ArrayList<>();
        Map<String, Map<String, Object>> groupedPlans = new LinkedHashMap<>();
        List<CartItem> checkoutItems = new ArrayList<>();

        if (cart != null && cart.getItems() != null) {
            for (CartItem item : cart.getItems()) {
                boolean isSelectedForCheckout = !filterBySelection || effectiveSelectedIds.contains(item.getId());
                if (checkoutPage && isSelectedForCheckout) {
                    checkoutItems.add(item);
                }

                String planName = item.getMealPlanName();
                if (planName == null || planName.isBlank()) {
                    if (!checkoutPage || isSelectedForCheckout) {
                        regularCartItems.add(item);
                    }
                    continue;
                }
                if (checkoutPage && !isSelectedForCheckout) {
                    continue;
                }

                Map<String, Object> group = groupedPlans.computeIfAbsent(planName, key -> {
                    Map<String, Object> value = new LinkedHashMap<>();
                    value.put("name", key);
                    value.put("items", new ArrayList<CartItem>());
                    value.put("total", BigDecimal.ZERO);
                    value.put("available", true);

                    var notes = jdbc.query(
                        "SELECT p.name, mpi.quantity, p.price " +
                        "FROM dbo.fitfood_meal_plans mp " +
                        "JOIN dbo.fitfood_meal_plan_items mpi ON mpi.meal_plan_id = mp.id " +
                        "JOIN dbo.fitfood_products p ON p.id = mpi.product_id " +
                        "WHERE mp.name = ? ORDER BY p.name", (rs, rowNum) -> {
                            Map<String, Object> note = new LinkedHashMap<>();
                            note.put("name", rs.getString("name"));
                            note.put("quantity", rs.getInt("quantity"));
                            note.put("price", rs.getBigDecimal("price"));
                            note.put("subtotal", rs.getBigDecimal("price").multiply(BigDecimal.valueOf(rs.getInt("quantity"))));
                            return note;
                        }, key);
                    value.put("notes", notes);
                    return value;
                });
                @SuppressWarnings("unchecked")
                List<CartItem> planItems = (List<CartItem>) group.get("items");
                planItems.add(item);
                if (item.getProduct() == null || !item.getProduct().isActive()) {
                    group.put("available", false);
                }
                BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
                group.put("total", ((BigDecimal) group.get("total")).add(lineTotal));
            }
        }
        Set<Long> soldOutItemIds = new LinkedHashSet<>();
        if (cart != null && cart.getItems() != null) {
            for (CartItem item : cart.getItems()) {
                if (isSoldOut(item)) soldOutItemIds.add(item.getId());
            }
        }
        model.addAttribute("soldOutItemIds", soldOutItemIds);
        if (checkoutPage && !soldOutItemIds.isEmpty()) {
            redirect.addFlashAttribute("warningMessage", "Vui lòng xóa sản phẩm hết hàng khỏi giỏ hàng trước khi đặt hàng.");
            return "redirect:/cart";
        }
        model.addAttribute("regularCartItems", regularCartItems);
        model.addAttribute("coveredCombos", regularCartItems.stream().anyMatch(i -> i.getComboId() != null) && cart != null
                ? combos.coveredCombosInCart(cart.getId()) : List.of());
        model.addAttribute("mealPlanGroups", new ArrayList<>(groupedPlans.values()));

        BigDecimal cartTotal = BigDecimal.ZERO;
        BigDecimal promotionSubtotal = BigDecimal.ZERO;
        List<CartItem> itemsForTotal = checkoutPage ? checkoutItems : (cart != null && cart.getItems() != null ? cart.getItems() : List.of());
        for (CartItem item : itemsForTotal) {
            if (item.getUnitPrice() != null && item.getQuantity() > 0) {
                BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
                cartTotal = cartTotal.add(lineTotal);
                if (!checkoutPage && item.getProduct() != null && item.getProduct().isActive()) {
                    promotionSubtotal = promotionSubtotal.add(lineTotal);
                }
            }
        }
        model.addAttribute("cartTotal", cartTotal);
        if (!checkoutPage) {
            model.addAttribute("promotionSubtotal", promotionSubtotal);
            model.addAttribute("promotionNow", java.time.LocalDateTime.now());
            var usedPromotionIds = promotionUsage.usedPromotionIds(user.getId());
            BigDecimal eligibleSubtotal = promotionSubtotal;
            model.addAttribute("usedPromotionIds", usedPromotionIds);
            model.addAttribute("availablePromotions", promotionService.findAll(null).stream()
                    .filter(Promotion::isCurrentlyValid)
                    .sorted(java.util.Comparator.comparingInt(promotion ->
                            usedPromotionIds.contains(promotion.getId()) ? 2
                            : eligibleSubtotal.signum() > 0
                              && eligibleSubtotal.compareTo(promotion.minimumOrderAmount()) >= 0 ? 0 : 1))
                    .toList());
        }

        String defaultPhone = "";
        var profiles = jdbc.queryForList(
                "SELECT phone FROM dbo.fitfood_customer_profiles WHERE user_id = ?",
                user.getId());
        if (!profiles.isEmpty()) {
            Object p = profiles.get(0).get("phone");
            if (p != null) defaultPhone = p.toString();
        }
        var previousAddresses = jdbc.queryForList("""
                SELECT TOP 1 d.delivery_address
                FROM dbo.fitfood_orders o
                JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
                WHERE o.user_id = ? AND d.delivery_address IS NOT NULL
                  AND LTRIM(RTRIM(d.delivery_address)) <> N''
                ORDER BY o.placed_at DESC, o.id DESC, d.id DESC
                """, String.class, user.getId());
        model.addAttribute("customerFullName", user.getFullName() == null ? "" : user.getFullName());
        model.addAttribute("customerPhone", defaultPhone);
        model.addAttribute("customerAddress", previousAddresses.isEmpty() ? "" : previousAddresses.get(0));

        if (checkoutPage && (cart == null
                || cart.getItems() == null
                || cart.getItems().isEmpty()
                || checkoutItems.isEmpty())) {
            return "redirect:/cart";
        }

        if (checkoutPage && checkoutItems.stream().anyMatch(i -> i.getProduct() == null || !i.getProduct().isActive() || soldOutItemIds.contains(i.getId()))) {
            return "redirect:/cart?unavailable=1";
        }

        if (checkoutPage && checkoutItems.stream().anyMatch(i -> i.getQuantity() > MAX_CART_ITEM_QUANTITY)) {
            redirect.addFlashAttribute("warningMessage", CART_LIMIT_MESSAGE);
            return "redirect:/cart";
        }

        if (checkoutPage) {
            String warning = toppingStock.warningForCart(checkoutItems);
            if (warning != null) {
                redirect.addFlashAttribute("warningMessage", warning);
                return "redirect:/cart";
            }
        }

        if (checkoutPage && CheckoutQuantityLimit.exceeded(checkoutItems)) {
            redirect.addFlashAttribute("warningMessage", CheckoutQuantityLimit.MESSAGE);
            return "redirect:/cart";
        }

        List<Long> selectedCheckoutItemIds = new ArrayList<>();
        for (CartItem ci : checkoutItems) {
            selectedCheckoutItemIds.add(ci.getId());
        }
        model.addAttribute("selectedCheckoutItemIds", selectedCheckoutItemIds);

        model.addAttribute("checkoutPage", checkoutPage);
        if (checkoutPage) {
            model.addAttribute("wardRates", shippingService.wardRates());
            model.addAttribute("pointBalance", loyalty.balance(user.getId()));
        }
        model.addAttribute("rewardTickets", rewardVouchers.available(user.getId()));
        return "cart";
    }

    @PostMapping("/add")
    public String addToCart(@AuthenticationPrincipal UserDetails userDetails,
                            @RequestParam("productId") Long productId,
                            @RequestParam(value = "quantity", defaultValue = "1") int quantity,
                            @RequestParam(value = "variantOptions", required = false) String variantOptions,
                            @RequestParam(value = "foodNote", required = false) String foodNote,
                            @RequestParam(defaultValue = "false") boolean stayOnMenu,
                            RedirectAttributes redirectAttributes,
                            HttpServletResponse response) throws java.io.IOException {
        if (userDetails == null) {
            return "redirect:/dang-nhap";
        }
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        Product product = productRepository.findById(productId).orElse(null);

        if (user != null && product != null && quantity > 0) {
            if (!product.isActive() || availableStock(product.getId()) <= 0) {
                if (stayOnMenu) {
                    response.setStatus(HttpServletResponse.SC_CONFLICT);
                    return null;
                }
                redirectAttributes.addFlashAttribute("warningMessage", "Sản phẩm tạm hết hàng.");
                return "redirect:/cart";
            }
            if (quantity > MAX_ADD_TO_CART_QUANTITY) {
                if (stayOnMenu) {
                    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                    return null;
                }
                redirectAttributes.addFlashAttribute("warningMessage", ADD_LIMIT_MESSAGE);
                return "redirect:/cart";
            }

            Cart cart = cartRepository.findByUserId(user.getId()).orElseGet(() -> {
                Cart newCart = new Cart();
                newCart.setUser(user);
                return cartRepository.save(newCart);
            });

            CartItem matchedItem;
            VariantPricing.Selection selection;
            BigDecimal finalUnitPrice;
            try {
                var counts = VariantPricing.counts(variantOptions);
                matchedItem = cart.getItems().stream()
                        .filter(item -> item.getComboId() == null && item.getMealPlanName() == null
                                && item.getProduct().getId().equals(productId)
                                && (item.getVariantOptions() != null || item.getVariantName() == null)
                                && counts.equals(VariantPricing.counts(item.getVariantOptions())))
                        .findFirst().orElse(null);
                int portions = quantity + (matchedItem == null ? 0 : matchedItem.getQuantity());
                counts.replaceAll((id, count) -> Math.multiplyExact(count, portions));
                String warning = toppingStock.warning(counts);
                if (warning != null) {
                    if (stayOnMenu) {
                        response.setStatus(HttpServletResponse.SC_CONFLICT);
                        response.setContentType("text/plain;charset=UTF-8");
                        response.getWriter().write(warning);
                        return null;
                    }
                    redirectAttributes.addFlashAttribute("warningMessage", warning);
                    return "redirect:/cart";
                }
                selection = pricing.resolve(productId, variantOptions);
                finalUnitPrice = product.getPrice().add(selection.extraPrice());
                if (finalUnitPrice.signum() < 0) throw new IllegalArgumentException();
            } catch (IllegalArgumentException e) {
                if (stayOnMenu) {
                    response.setStatus(422);
                    return null;
                }
                redirectAttributes.addFlashAttribute("warningMessage", "Vui lòng kiểm tra lại tùy chọn món ăn.");
                return "redirect:/cart";
            }

            if (matchedItem != null) {
                long updatedQuantity = (long) matchedItem.getQuantity() + quantity;
                if (updatedQuantity > MAX_CART_ITEM_QUANTITY) {
                    if (stayOnMenu) {
                        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                        return null;
                    }
                    redirectAttributes.addFlashAttribute("warningMessage", CART_LIMIT_MESSAGE);
                    return "redirect:/cart";
                }
                matchedItem.setQuantity((int) updatedQuantity);
                matchedItem.setUnitPrice(finalUnitPrice);
                matchedItem.setVariantName(selection.name());
                matchedItem.setVariantOptions(selection.options());
                matchedItem.setExtraCalories(selection.options() == null ? null : selection.calories());
                if (foodNote != null && !foodNote.isBlank()) {
                    matchedItem.setFoodNote(foodNote.trim());
                }
                cartItemRepository.save(matchedItem);
            } else {
                CartItem newItem = new CartItem();
                newItem.setCart(cart);
                newItem.setProduct(product);
                newItem.setQuantity(quantity);
                newItem.setUnitPrice(finalUnitPrice);
                newItem.setVariantName(selection.name());
                newItem.setVariantOptions(selection.options());
                newItem.setExtraCalories(selection.options() == null ? null : selection.calories());
                if (foodNote != null && !foodNote.isBlank()) {
                    newItem.setFoodNote(foodNote.trim());
                }
                cartItemRepository.save(newItem);
            }
            if (stayOnMenu) {
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                return null;
            }
            redirectAttributes.addFlashAttribute("successMessage", "Thêm món vào giỏ hàng thành công!");
        } else if (stayOnMenu) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return null;
        }
        return "redirect:/cart";
    }

    @PostMapping("/update-quantity")
    public String updateQuantity(@AuthenticationPrincipal UserDetails userDetails,
                                 @RequestParam("itemId") Long itemId,
                                 @RequestParam(value = "change", defaultValue = "0") int change,
                                 @RequestParam(value = "quantity", required = false) Integer quantity,
                                 RedirectAttributes redirectAttributes) {
        if (userDetails == null) {
            return "redirect:/dang-nhap";
        }
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        Optional<CartItem> optItem = cartItemRepository.findById(itemId);
        if (optItem.isPresent()) {
            CartItem item = optItem.get();
            if (item.getCart() == null || item.getCart().getUser() == null
                    || !item.getCart().getUser().getId().equals(user.getId())) {
                return "redirect:/cart";
            }
            if (isSoldOut(item)) {
                redirectAttributes.addFlashAttribute("warningMessage", "Sản phẩm tạm hết hàng, bạn chỉ có thể xóa sản phẩm này.");
                return "redirect:/cart";
            }
            long newQuantity = quantity != null ? quantity : (long) item.getQuantity() + change;
            if (newQuantity < 1) {
                redirectAttributes.addFlashAttribute("warningMessage", "Không thể trừ thêm! Số lượng tối thiểu là 1.");
            } else if (newQuantity > MAX_CART_ITEM_QUANTITY && newQuantity >= item.getQuantity()) {
                redirectAttributes.addFlashAttribute("warningMessage", CART_LIMIT_MESSAGE);
            } else {
                if (item.getComboId() != null && !allowsComboQuantity(item, (int) newQuantity)) {
                    redirectAttributes.addFlashAttribute("warningMessage", "Combo đã đóng bán hoặc không đủ suất.");
                    return "redirect:/cart";
                }
                item.setQuantity((int) newQuantity);
                cartItemRepository.save(item);
            }
        }
        return "redirect:/cart";
    }

    @PostMapping("/update-quantity/ajax")
    @ResponseBody
    public Map<String, Object> updateQuantityAjax(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam("itemId") Long itemId,
            @RequestParam(value = "change", defaultValue = "0") int change,
            @RequestParam(value = "quantity", required = false) Integer quantity,
            HttpServletResponse response) {

        Map<String, Object> res = new LinkedHashMap<>();
        if (userDetails == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            res.put("ok", false);
            return res;
        }
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            res.put("ok", false);
            return res;
        }

        Optional<CartItem> optItem = cartItemRepository.findById(itemId);
        if (optItem.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            res.put("ok", false);
            return res;
        }

        CartItem item = optItem.get();
        Cart cart = item.getCart();
        if (cart == null || cart.getUser() == null || !cart.getUser().getId().equals(user.getId())) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.put("ok", false);
            return res;
        }

        if (isSoldOut(item)) {
            res.put("ok", false);
            res.put("warningMessage", "Sản phẩm tạm hết hàng, bạn chỉ có thể xóa sản phẩm này.");
            res.put("quantity", item.getQuantity());
            return res;
        }
        long newQuantity = quantity != null ? quantity : (long) item.getQuantity() + change;
        if (newQuantity < 1) {
            res.put("ok", false);
            res.put("warningMessage", "Không thể trừ thêm! Số lượng tối thiểu là 1.");
            res.put("quantity", item.getQuantity());
            return res;
        }
        if (newQuantity > MAX_CART_ITEM_QUANTITY && newQuantity >= item.getQuantity()) {
            res.put("ok", false);
            res.put("warningMessage", CART_LIMIT_MESSAGE);
            res.put("quantity", item.getQuantity());
            return res;
        }

        if (item.getComboId() != null && !allowsComboQuantity(item, (int) newQuantity)) {
            res.put("ok", false);
            res.put("warningMessage", "Combo đã đóng bán hoặc không đủ suất.");
            res.put("quantity", item.getQuantity());
            return res;
        }
        item.setQuantity((int) newQuantity);
        cartItemRepository.save(item);

        Cart freshCart = cartRepository.findByUserId(user.getId()).orElse(cart);
        campaigns.priceItems(freshCart.getItems());
        BigDecimal cartTotal = BigDecimal.ZERO;
        BigDecimal promotionSubtotal = BigDecimal.ZERO;
        int itemCount = 0;

        if (freshCart != null && freshCart.getItems() != null) {
            for (CartItem ci : freshCart.getItems()) {
                if (ci.getQuantity() > 0) {
                    itemCount++;
                    if (ci.getUnitPrice() != null) {
                        BigDecimal line = ci.getUnitPrice().multiply(BigDecimal.valueOf(ci.getQuantity()));
                        cartTotal = cartTotal.add(line);
                        if (ci.getProduct() != null && ci.getProduct().isActive()) {
                            promotionSubtotal = promotionSubtotal.add(line);
                        }
                    }
                }
            }
        }

        BigDecimal lineTotal = (item.getUnitPrice() != null)
                ? item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()))
                : BigDecimal.ZERO;

        res.put("ok", true);
        res.put("itemId", item.getId());
        res.put("quantity", item.getQuantity());
        res.put("lineTotal", lineTotal);
        res.put("cartTotal", cartTotal);
        res.put("promotionSubtotal", promotionSubtotal);
        res.put("cartCount", itemCount);
        return res;
    }

    @PostMapping("/remove")
    public String removeItem(@AuthenticationPrincipal UserDetails userDetails,
                             @RequestParam("itemId") Long itemId,
                             RedirectAttributes redirectAttributes) {
        if (userDetails == null) {
            return "redirect:/dang-nhap";
        }
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) {
            return "redirect:/dang-nhap";
        }

        Optional<CartItem> optItem = cartItemRepository.findById(itemId);
        if (optItem.isPresent()) {
            CartItem item = optItem.get();
            Cart cart = item.getCart();
            if (cart != null && cart.getUser() != null && cart.getUser().getId().equals(user.getId())) {
                if (cart.getItems() != null) {
                    cart.getItems().removeIf(i -> i.getId().equals(itemId));
                }
                cartItemRepository.delete(item);
                cartRepository.save(cart);
            }
        }
        redirectAttributes.addFlashAttribute("successMessage", "Đã xóa món khỏi giỏ hàng thành công!");
        return "redirect:/cart";
    }

    @PostMapping("/remove-selected")
    @org.springframework.transaction.annotation.Transactional
    public String removeSelected(@AuthenticationPrincipal UserDetails userDetails,
                                 @RequestParam(value = "itemIds", required = false) List<Long> itemIds,
                                 RedirectAttributes redirectAttributes) {
        if (userDetails == null) return "redirect:/dang-nhap";
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) return "redirect:/dang-nhap";
        Cart cart = cartRepository.findByUserId(user.getId()).orElse(null);
        if (cart == null || itemIds == null || itemIds.isEmpty()) return "redirect:/cart";

        Set<Long> selected = new LinkedHashSet<>(itemIds);
        Set<String> selectedPlans = new LinkedHashSet<>();
        for (CartItem item : cart.getItems()) {
            if (selected.contains(item.getId()) && item.getMealPlanName() != null
                    && !item.getMealPlanName().isBlank()) {
                selectedPlans.add(item.getMealPlanName());
            }
        }
        boolean removed = cart.getItems().removeIf(item -> selected.contains(item.getId())
                || (item.getMealPlanName() != null && selectedPlans.contains(item.getMealPlanName())));
        if (removed) {
            cartRepository.save(cart);
            redirectAttributes.addFlashAttribute("successMessage", "Đã xóa các món đã chọn khỏi giỏ hàng thành công!");
        }
        return "redirect:/cart";
    }

    @PostMapping("/remove-all")
    @org.springframework.transaction.annotation.Transactional
    public String removeAll(@AuthenticationPrincipal UserDetails userDetails,
                            RedirectAttributes redirectAttributes) {
        if (userDetails == null) return "redirect:/dang-nhap";
        AppUser user = appUserRepository.findByEmailIgnoreCase(userDetails.getUsername()).orElse(null);
        if (user == null) return "redirect:/dang-nhap";
        Cart cart = cartRepository.findByUserId(user.getId()).orElse(null);
        if (cart != null && !cart.getItems().isEmpty()) {
            cart.getItems().clear();
            cartRepository.save(cart);
            redirectAttributes.addFlashAttribute("successMessage", "Đã xóa tất cả món khỏi giỏ hàng thành công!");
        }
        return "redirect:/cart";
    }
    private int availableStock(Long productId) {
        List<Integer> stock = jdbc.queryForList("""
                SELECT COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0)
                FROM dbo.fitfood_products p
                LEFT JOIN dbo.fitfood_inventory i ON i.product_id = p.id
                WHERE p.id = ?
                """, Integer.class, productId);
        return stock.isEmpty() ? 0 : stock.get(0);
    }

    private boolean isSoldOut(CartItem item) {
        return item.getComboId() == null
                && (item.getMealPlanName() == null || item.getMealPlanName().isBlank())
                && (item.getProduct() == null || availableStock(item.getProduct().getId()) <= 0);
    }

    private boolean allowsComboQuantity(CartItem item, int quantity) {
        int total = quantity + item.getCart().getItems().stream()
                .filter(other -> !item.getId().equals(other.getId()) && item.getComboId().equals(other.getComboId()))
                .mapToInt(CartItem::getQuantity).sum();
        return combos.find(item.getComboId()).allows(total);
    }
}
