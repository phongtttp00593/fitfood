package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.combo.ComboService;
import com.fitfood.community.ReviewWishlistService;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class HomeController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.CampaignService campaigns;
    @org.springframework.beans.factory.annotation.Autowired
    private ReviewWishlistService reviewWishlistService;
    @org.springframework.beans.factory.annotation.Autowired
    private AppUserRepository appUsers;

    private final JdbcTemplate jdbc;
    private final ComboService combos;

    public HomeController(JdbcTemplate jdbc, ComboService combos) {
        this.jdbc = jdbc;
        this.combos = combos;
    }

    @GetMapping("/lien-he")
    public String contact() {
        return "contact";
    }

    @GetMapping("/chung-toi")
    public String about() {
        return "about";
    }

    @GetMapping("/")
    public String home(Model model) {
        var deals = campaigns.active();
        model.addAttribute("deals", deals);
        model.addAttribute("featuredProducts", jdbc.query("""
            SELECT TOP (8)
                p.id,
                p.name,
                p.description,
                p.price,
                p.image_url,
                c.name AS category_name
            FROM dbo.fitfood_products p
            INNER JOIN dbo.fitfood_categories c
                ON c.id = p.category_id
            OUTER APPLY (
                SELECT COALESCE(SUM(oi.quantity), 0) AS sold_qty
                FROM dbo.fitfood_order_items oi
                INNER JOIN dbo.fitfood_orders o
                    ON o.id = oi.order_id
                WHERE oi.product_id = p.id
                  AND o.status <> N'Đã hủy'
            ) sales
            WHERE p.active = 1
              AND c.active = 1
            ORDER BY sales.sold_qty DESC, p.created_at DESC, p.id DESC
            """, (rs, rowNum) -> {
                var deal = deals.get(rs.getLong("id"));
                BigDecimal price = deal == null ? rs.getBigDecimal("price") : deal.price();
                DecimalFormat formatter = new DecimalFormat(
                    "#,##0",
                    DecimalFormatSymbols.getInstance(new Locale("vi", "VN"))
                );
                String imageUrl = rs.getString("image_url");
                if (imageUrl == null || imageUrl.isBlank()) {
                    imageUrl = "/images/hero-bowl.jpg";
                }
                return new FeaturedProduct(
                    rs.getLong("id"),
                    rs.getString("name"),
                    rs.getString("description"),
                    price,
                    formatter.format(price) + "đ",
                    imageUrl,
                    rs.getString("category_name") == null ? "Món ngon" : rs.getString("category_name")
                );
            }));
        return "index";
    }

    // ================= THUC DON =================

    @GetMapping("/session/status")
    @org.springframework.web.bind.annotation.ResponseBody
    public void sessionStatus() {}

    @GetMapping("/menu")
    public String menu(@AuthenticationPrincipal UserDetails principal, Model model) {
        Long currentUserId = resolveUserId(principal);
        model.addAttribute("ratingMap", reviewWishlistService.ratingSummaries());
        model.addAttribute("wishlistIds", reviewWishlistService.wishlistProductIds(currentUserId));
        var deals = campaigns.active();
        model.addAttribute("deals", deals);
        model.addAttribute("mealPlans", List.of());
        model.addAttribute("mealPlanDishes", Map.of());
        model.addAttribute("selectedMealPlanId", null);
        model.addAttribute("selectedMealPlanName", null);
        model.addAttribute("mealSlots", List.of());
        model.addAttribute("mealDishOptions", List.of());

        var menuProducts = jdbc.query("""
            SELECT
                p.id,
                p.name,
                p.description,
                p.price,
                p.image_url,
                COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0) AS stock
            FROM dbo.fitfood_products p
            INNER JOIN dbo.fitfood_categories c
                ON c.id = p.category_id
            LEFT JOIN dbo.fitfood_inventory i
                ON i.product_id = p.id
            WHERE p.active = 1
              AND c.active = 1
            ORDER BY p.name
            """, (rs, rowNum) -> new MenuProductWithStock(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("description"),
                deals.containsKey(rs.getLong("id")) ? deals.get(rs.getLong("id")).price() : rs.getBigDecimal("price"),
                rs.getString("image_url"),
                Math.max(0, rs.getInt("stock"))
            ));
        model.addAttribute("menuProducts", menuProducts);

        var offers = combos.list(null).stream().filter(o -> o.allows(1)).toList();
        model.addAttribute("offers", offers);
        model.addAttribute("comboGroups", combos.groups(offers));
        var categories = new ArrayList<>(jdbc.queryForList("""
            SELECT c.name
            FROM dbo.fitfood_categories c
            WHERE c.active = 1
            ORDER BY c.name
            """, String.class));
        categories.removeIf("Combo"::equalsIgnoreCase);
        categories.add(0, "Combo");
        model.addAttribute("categories", categories);

        BigDecimal minPrice = menuProducts.stream().map(MenuProductWithStock::price)
                .min(BigDecimal::compareTo).orElse(null);
        model.addAttribute("minPriceLabel", minPrice == null ? null
            : new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(new Locale("vi", "VN")))
                .format(minPrice) + "đ");

        model.addAttribute("products", jdbc.query("""
            SELECT
                p.id,
                p.name,
                p.description,
                p.price,
                p.image_url,
                c.name AS category_name,
                COALESCE(p.stock, 0) - COALESCE(i.reserved_quantity, 0) AS stock
            FROM dbo.fitfood_products p
            INNER JOIN dbo.fitfood_categories c
                ON c.id = p.category_id
            LEFT JOIN dbo.fitfood_inventory i
                ON i.product_id = p.id
            WHERE p.active = 1
              AND c.active = 1
            ORDER BY p.name
            """, (rs, rowNum) -> {
                var deal = deals.get(rs.getLong("id"));
                BigDecimal price = deal == null ? rs.getBigDecimal("price") : deal.price();
                DecimalFormat formatter = new DecimalFormat(
                    "#,##0",
                    DecimalFormatSymbols.getInstance(new Locale("vi", "VN"))
                );
                return new MenuPageProductWithStock(
                    rs.getLong("id"),
                    rs.getString("name"),
                    rs.getString("description"),
                    price,
                    formatter.format(price) + "đ",
                    rs.getString("image_url"),
                    rs.getString("category_name"),
                    Math.max(0, rs.getInt("stock"))
                );
            }).stream()
                .sorted(java.util.Comparator.comparingInt(product -> {
                    var deal = deals.get(product.id());
                    return deal != null ? 0 : 1;
                }))
                .toList());

        return "menu";
    }

    @GetMapping("/product")
    public String product(@AuthenticationPrincipal UserDetails principal,
                          @RequestParam(value = "id", required = false) Long id, Model model) {
        var deals = campaigns.active();
        model.addAttribute("deals", deals);
        if (id == null || id <= 0) {
            return "redirect:/menu";
        }

        List<FeaturedProduct> matches = jdbc.query("""
            SELECT
                p.id,
                p.name,
                p.description,
                p.price,
                p.image_url,
                c.name AS category_name
            FROM dbo.fitfood_products p
            LEFT JOIN dbo.fitfood_categories c
                ON c.id = p.category_id
            WHERE p.id = ?
              AND p.active = 1
              AND c.active = 1
            """, (rs, rowNum) -> {
                var deal = deals.get(rs.getLong("id"));
                BigDecimal price = deal == null ? rs.getBigDecimal("price") : deal.price();
                DecimalFormat formatter = new DecimalFormat(
                    "#,##0",
                    DecimalFormatSymbols.getInstance(new Locale("vi", "VN"))
                );
                String imageUrl = rs.getString("image_url");
                if (imageUrl == null || imageUrl.isBlank()) {
                    imageUrl = "/images/hero-bowl.jpg";
                }
                return new FeaturedProduct(
                    rs.getLong("id"),
                    rs.getString("name"),
                    rs.getString("description"),
                    price,
                    formatter.format(price) + "đ",
                    imageUrl,
                    rs.getString("category_name") == null ? "Món ngon" : rs.getString("category_name")
                );
            }, id);

        if (matches.isEmpty()) {
            return "redirect:/menu";
        }

        model.addAttribute("product", matches.get(0));
        Long currentUserId = resolveUserId(principal);
        model.addAttribute("ratingSummary", reviewWishlistService.productRatingSummary(id));
        model.addAttribute("reviews", reviewWishlistService.productReviews(id));
        model.addAttribute("canReview", reviewWishlistService.canUserReviewProduct(currentUserId, id));
        model.addAttribute("isWishlisted", reviewWishlistService.wishlistProductIds(currentUserId).contains(id));
        model.addAttribute("variantGroups", loadProductVariantGroups(id));
        model.addAttribute("relatedProducts", jdbc.query("""
            SELECT TOP (4) p.id, p.name, p.price, p.image_url
            FROM dbo.fitfood_products p
            WHERE p.active = 1 AND p.id <> ?
              AND p.category_id = (
                  SELECT category_id FROM dbo.fitfood_products WHERE id = ?)
            ORDER BY p.name
            """, (rs, rowNum) -> new RelatedProduct(
                rs.getLong("id"),
                rs.getString("name"),
                deals.containsKey(rs.getLong("id")) ? deals.get(rs.getLong("id")).price() : rs.getBigDecimal("price"),
                rs.getString("image_url")), id, id));

        return "product";
    }

    @GetMapping("/product/variants")
    @org.springframework.web.bind.annotation.ResponseBody
    public List<Map<String, Object>> productVariants(@RequestParam("id") Long id) {
        if (id == null || id <= 0) {
            return List.of();
        }
        return loadProductVariantGroups(id);
    }

    private Long resolveUserId(UserDetails principal) {
        if (principal == null) return null;
        return appUsers.findByEmailIgnoreCase(principal.getUsername()).map(AppUser::getId).orElse(null);
    }

    private List<Map<String, Object>> loadProductVariantGroups(Long productId) {
        List<Map<String, Object>> groups = jdbc.queryForList("""
            SELECT id, group_name, is_required, allow_multiple, max_select, sort_order
            FROM dbo.food_variant_groups
            WHERE food_id = ?
            ORDER BY sort_order, id
            """, productId);

        for (Map<String, Object> group : groups) {
            Long groupId = ((Number) group.get("id")).longValue();
            group.put("options", jdbc.queryForList("""
                SELECT id, option_name, extra_price, extra_calories, stock, is_default, is_available
                FROM dbo.food_variant_options
                WHERE group_id = ?
                  AND is_available = 1
                ORDER BY id
                """, groupId));
        }
        return groups;
    }

    public record MenuPageProduct(
            Long id,
            String name,
            String description,
            BigDecimal price,
            String priceLabel,
            String imageUrl,
            String categoryName) {
    }

    public record MenuPageProductWithStock(
            Long id,
            String name,
            String description,
            BigDecimal price,
            String priceLabel,
            String imageUrl,
            String categoryName,
            Integer stock) {
    }

    public record MenuProduct(
            Long id,
            String name,
            String description,
            BigDecimal price,
            String imageUrl) {
    }

    public record MenuProductWithStock(
            Long id,
            String name,
            String description,
            BigDecimal price,
            String imageUrl,
            Integer stock) {
    }

    public record RelatedProduct(
            Long id,
            String name,
            BigDecimal price,
            String imageUrl) {
    }

    public record FeaturedProduct(
            Long id,
            String name,
            String description,
            BigDecimal price,
            String priceLabel,
            String imageUrl,
            String categoryName) {
    }
}
