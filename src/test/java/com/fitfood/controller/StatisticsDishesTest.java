package com.fitfood.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.ui.ExtendedModelMap;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import static org.junit.jupiter.api.Assertions.*;

class StatisticsDishesTest {
    private String render(ExtendedModelMap model) {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context = new Context();
        context.setVariables(model);
        return engine.process("reports", Set.of(".report-table"), context);
    }

    @Test
    void emptyPeriod() {
        var model = new ExtendedModelMap();
        model.addAttribute("soldDishes", List.of());
        model.addAttribute("recentOrders", List.of());
        var html = render(model);
        assertTrue(html.contains("Chưa bán món nào"));
        assertTrue(html.contains("Chưa có dữ liệu đơn hàng"));
    }

    @Test
    @EnabledIfSystemProperty(named = "fitfood.reportDate", matches = ".+")
    void verifyFilteredSalesAgainstOrderItems() throws Exception {
        var props = new Properties();
        try (var input = new ClassPathResource("application.properties").getInputStream()) {
            props.load(input);
        }
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                props.getProperty("spring.datasource.url"), props.getProperty("spring.datasource.username"),
                props.getProperty("spring.datasource.password")));
        var day = LocalDate.parse(System.getProperty("fitfood.reportDate"));
        var model = new ExtendedModelMap();
        new StatisticsController(jdbc).reports("day", day.toString(), null, null, null, null, model);
        Long expected = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CAST(quantity AS bigint)), 0)
                FROM dbo.fitfood_order_items WHERE order_id IN (
                    SELECT o.id FROM dbo.fitfood_orders o
                    JOIN dbo.fitfood_payments p ON p.order_id = o.id
                    WHERE o.placed_at >= ? AND o.placed_at < ?
                      AND p.status = N'Đã thanh toán' AND o.status <> N'Đã hủy')
                """, Long.class, day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        assertEquals(expected, model.get("totalProductsSold"));
        String html = render(model);
        assertTrue(html.contains("Món đã đặt"));
        var dishes = (List<?>) model.get("soldDishes");
        for (var dish : dishes) {
            assertNotNull(((Map<?, ?>) dish).get("quantity"));
        }
        System.out.println("Sales check: " + dishes.size() + " dishes, " + expected + " units");
    }
}
