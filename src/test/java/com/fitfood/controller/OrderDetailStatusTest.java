package com.fitfood.controller;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OrderDetailStatusTest {
    private final TestingAuthenticationToken admin = new TestingAuthenticationToken("admin", null, "ROLE_ADMIN");
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OrderController controller = new OrderController(jdbc);

    @ParameterizedTest
    @CsvSource({"Chờ xác nhận,Đang xử lý", "Đang xử lý,Đang giao", "Đang giao,Hoàn thành",
                "Hoàn thành,", "Đã hủy,"})
    void renderAllowedTransitions(String current, String next) {
        doReturn(List.of(Map.of("id", 27L, "status", current, "paymentStatus", "Chưa thanh toán",
                        "customerName", "Test", "email", "", "phone", "", "address", "")),
                List.of()).when(jdbc).query(anyString(), any(RowMapper.class), eq(27L));
        var model = new ExtendedModelMap();
        var view = controller.detail(27L, admin, model);
        var options = next == null ? List.of() : List.of(next, "Đã hủy");
        assertEquals(options, model.get("nextStatuses"));

        var html = render(view, model, ".invoice-info", "dialog");
        assertTrue(html.contains(current));
        assertEquals(next != null, html.contains("HÓA ĐƠN HD-27"));
        assertEquals(next != null, html.contains("/admin/orders/27/status"));
        if (next != null) {
            assertTrue(html.contains("Đổi trạng thái"));
            assertTrue(html.contains("id=\"confirm-change\""));
            assertTrue(html.contains("<select name=\"status\""));
            assertTrue(html.contains("Lưu trạng thái"));
            options.forEach(status -> assertTrue(html.contains("value=\"" + status + "\"")));
            assertTrue(html.contains("name=\"returnToDetail\""));
        }
    }

    private String render(String view, ExtendedModelMap model, String... selectors) {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var request = new MockHttpServletRequest();
        var app = JakartaServletWebApplication.buildApplication(request.getServletContext());
        var context = new WebContext(app.buildExchange(request, new MockHttpServletResponse()));
        context.setVariables(model);
        return engine.process(view, java.util.Set.of(selectors), context);
    }

    @Test
    void displaysItemsAndTotalsWithoutNote() {
        var model = new ExtendedModelMap();
        model.addAttribute("items", List.of(Map.of("productName", "Cơm cá hồi", "quantity", 2,
                "unitPrice", 137000, "lineTotal", 274000)));
        model.addAttribute("invoice", Map.of("note", "", "subtotal", 274000, "promotionCode", "TEST10",
                "discount", 76000, "deliveryFee", 45000, "total", 243000));
        var html = render("admin-invoice-detail", model, ".invoice-items-wrap", ".invoice-bottom-grid");
        assertFalse(html.contains("invoice-note"));
        for (var value : List.of("Cơm cá hồi", "137.000 đ", "274.000 đ", "TEST10", "− 76.000 đ", "45.000 đ", "243.000 đ")) {
            assertTrue(html.contains(value), value);
        }
    }

    @ParameterizedTest
    @CsvSource({"Chờ xác nhận,Đang xử lý", "Đang xử lý,Đang giao", "Đang giao,Hoàn thành"})
    void successfulTransitionReturnsToDetailWithMessage(String current, String next) {
        doReturn(List.of(current), List.of("Chưa thanh toán"))
                .when(jdbc).query(anyString(), any(RowMapper.class), eq(27L));
        var redirect = new RedirectAttributesModelMap();
        assertEquals("redirect:/admin/orders/27",
                controller.updateStatus(27L, next, true, "", "all", admin, redirect));
        verify(jdbc).update(contains("UPDATE dbo.fitfood_orders"), eq(next), eq(0), eq(0),
                eq(27L), eq(0), isNull());
        assertTrue(redirect.getFlashAttributes().containsKey("success"));
        if ("Hoàn thành".equals(next)) {
            verify(jdbc).update(contains("SET status = N'Đã giao'"), eq(27L));
            verify(jdbc).update(contains("SET status = N'Đã thanh toán'"), eq(27L));
        }
    }

    @Test
    void cancellationReleasesPromotionAndCombo() {
        var promotions = mock(com.fitfood.promotion.PromotionUsageService.class);
        var combos = mock(com.fitfood.combo.ComboService.class);
        var toppings = mock(ToppingStock.class);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "toppingStock", toppings);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "promotionUsage", promotions);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "combos", combos);
        doReturn(List.of("Đang xử lý"), List.of("Chưa thanh toán"))
                .when(jdbc).query(anyString(), any(RowMapper.class), eq(27L));
        var redirect = new RedirectAttributesModelMap();
        assertEquals("redirect:/admin/orders/27",
                controller.updateStatus(27L, "Đã hủy", true, "", "all", admin, redirect));
        verify(promotions).releaseForOrder(27L);
        verify(combos).release(27L);
        verify(toppings).release(27L);
        verify(jdbc).update(contains("Giao thất bại"), eq(27L));
    }

    @Test
    void employeeCannotSkipDelivery() {
        var employee = new TestingAuthenticationToken("staff", null, "ROLE_EMPLOYEE");
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("staff"))).thenReturn(9L);
        doReturn(List.of("Đang xử lý")).when(jdbc)
                .query(anyString(), any(RowMapper.class), eq(27L), eq(9L));
        var redirect = new RedirectAttributesModelMap();
        controller.updateStatus(27L, "Hoàn thành", true, "", "all", employee, redirect);
        assertTrue(redirect.getFlashAttributes().containsKey("error"));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void rejectedTransitionReturnsToDetailWithError() {
        doReturn(List.of("Đã hủy")).when(jdbc).query(anyString(), any(RowMapper.class), eq(27L));
        var redirect = new RedirectAttributesModelMap();
        assertEquals("redirect:/admin/orders/27",
                controller.updateStatus(27L, "Đang giao", true, "", "all", admin, redirect));
        assertTrue(redirect.getFlashAttributes().containsKey("error"));
    }
}
