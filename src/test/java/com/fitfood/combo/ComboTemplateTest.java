package com.fitfood.combo;

import com.fitfood.combo.ComboService.Dish;
import com.fitfood.combo.ComboService.Offer;
import com.fitfood.category.Product;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ComboTemplateTest {
    private final SpringTemplateEngine engine = new SpringTemplateEngine();
    private WebContext context;

    @BeforeEach
    void prepareOffer() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        engine.setTemplateResolver(resolver);
        var request = new MockHttpServletRequest();
        var app = JakartaServletWebApplication.buildApplication(request.getServletContext());
        context = new WebContext(app.buildExchange(request, new MockHttpServletResponse()));
        var dishes = List.of(
                new Dish(1, "Cơm", BigDecimal.valueOf(65000), 15, 1, "/rice.jpg"),
                new Dish(2, "Nước cam", BigDecimal.valueOf(35000), 20, 1, "/orange.jpg"));
        var start = LocalDateTime.of(2026, 12, 1, 9, 0);
        context.setVariable("offers", List.of(new Offer(42, "Bữa trưa", 10,
                start, start.plusDays(30), 10, 3, true, false, dishes)));
    }

    @Test
    void menuFiltersByDiscountedPriceAndShowsBothDishes() {
        context.setVariable("comboGroups", java.util.Map.of(1L, List.of(
                new ComboService.Group(1, "Size", true, 1, List.of(
                        new ComboService.Choice(7, "L", BigDecimal.valueOf(5000), 30, 2))))));
        context.setVariable("products", List.of());
        String html = engine.process("menu", Set.of("#comboGrid"), context);
        String dishes = engine.process("menu", Set.of("#menuGrid"), context);
        assertTrue(!dishes.contains("/cart/combo"));
        assertTrue(html.contains("data-cat=\"Combo\""));
        assertTrue(html.contains("data-price=\"90000\""));
        assertTrue(html.contains("/rice.jpg") && html.contains("/orange.jpg"));
        assertTrue(html.contains("action=\"/cart/combo\""));
        assertTrue(html.contains("max=\"7\""));
        assertTrue(html.contains("Chi tiết combo") && html.contains("<form hidden"));
        assertTrue(html.contains("data-stock=\"2\""));
        assertTrue(html.contains("data-extra=\"5000\"") && html.contains("name=\"options\""));
    }

    @Test
    void selectedCoverReplacesDishImagesAndCanBeRemoved() {
        var start = LocalDateTime.of(2026, 12, 1, 9, 0);
        context.setVariable("offers", List.of(new Offer(7, "Bữa trưa", 10,
                start, start.plusDays(30), 10, 0, true, true, List.of(
                new Dish(1, "Cơm", BigDecimal.valueOf(65000), 15, 1, "/rice.jpg"),
                new Dish(2, "Nước cam", BigDecimal.valueOf(35000), 20, 1, "/orange.jpg")))));
        context.setVariable("products", List.of());
        String html = engine.process("menu", Set.of("#comboGrid"), context);
        assertTrue(html.contains("/images/combos/7") && !html.contains("/rice.jpg"));
        context.setVariable("_csrf", new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "test"));
        context.setVariable("isAdmin", true);
        context.setVariable("isEmployee", false);
        context.setVariable("dishes", List.of());
        context.setVariable("offer", ((List<?>)context.getVariable("offers")).get(0));
        String admin = engine.process("admin-combo-form", context);
        assertTrue(admin.contains("Lưu thay đổi") && !admin.contains("name=\"title\""));
        assertTrue(admin.contains("/images/combos/7") && admin.contains("name=\"removeCover\""));
    }

    @Test
    void adminShowsActiveSidebarIconAndDishImages() {
        context.setVariable("_csrf", new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "test"));
        context.setVariable("isAdmin", true);
        context.setVariable("isEmployee", false);
        context.setVariable("dishes", List.of());
        String html = engine.process("admin-combos", context);
        int link = html.indexOf("href=\"/admin/combos\"");
        String nav = html.substring(link, html.indexOf("</a>", link));
        assertTrue(nav.contains("<svg") && nav.contains("adm-nav-on"));
        assertTrue(nav.contains("<span>Combo</span>"));
        assertTrue(html.contains("href=\"/admin/combos/add\"") && html.contains("Tạo combo"));
        assertTrue(html.contains("href=\"/admin/combos/edit/42\""));
        assertTrue(html.contains("action=\"/admin/combos/delete/42\""));
        assertTrue(!html.contains("multipart/form-data") && !html.contains("name=\"percent\""));
        assertTrue(html.contains("/rice.jpg") && html.contains("/orange.jpg"));
    }

    @Test
    void createPageOnlyShowsNewComboForm() {
        context.setVariable("_csrf", new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "test"));
        context.setVariable("isAdmin", true);
        context.setVariable("isEmployee", false);
        var product = new Product();
        product.setId(15L);
        product.setName("Cơm");
        product.setPrice(BigDecimal.valueOf(65000));
        context.setVariable("dishes", List.of(product));
        String html = engine.process("admin-combo-form", context);
        assertTrue(html.contains("type=\"file\"") && html.contains("multipart/form-data"));
        assertTrue(html.contains("name=\"dish_15\"") && html.contains("name=\"title\""));
        assertTrue(!html.contains("Lưu thay đổi") && !html.contains("cb-list"));
        context.setVariable("draft", Map.of("title","Bữa tối", "percent","12", "quota","30",
                "start","2026-12-01T12:00", "end","2026-12-02T12:00","dish_15","2"));
        String retry = engine.process("admin-combo-form", context);
        assertTrue(retry.contains("value=\"Bữa tối\""), () -> retry.lines().filter(s -> s.contains("name=\"title\"")).findFirst().orElse(""));
        assertTrue(retry.contains("value=\"2\""), () -> retry.lines().filter(s -> s.contains("dish_15")).findFirst().orElse(""));
    }
}
