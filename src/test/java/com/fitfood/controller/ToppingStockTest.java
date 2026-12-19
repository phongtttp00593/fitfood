package com.fitfood.controller;

import com.fitfood.category.CartItem;
import java.util.List;
import java.io.IOException;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class ToppingStockTest {
    @Test void combinesPortionsAcrossCartRows() {
        var needed = new TreeMap<Long,Integer>();
        ToppingStock.addDish(needed, "5:2,6:1", 3);
        ToppingStock.addDish(needed, "5:1", 2);
        ToppingStock.addDish(needed, null, 4);
        assertEquals(Map.of(5L, 8, 6L, 3), needed);
    }

    // Local SQL Server only. No changes are committed.
    @Test
    @EnabledIfSystemProperty(named = "fitfood.testToppings", matches = "true")
    void reservesAndReturnsStockOnce() throws IOException {
        Properties config = new Properties();
        try (var stream = new ClassPathResource("application.properties").getInputStream()) {
            config.load(stream);
        }
        String url = config.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:sqlserver://localhost:1433;databaseName=FITFOOD;"));
        var source = new DriverManagerDataSource(url, config.getProperty("spring.datasource.username"),
                config.getProperty("spring.datasource.password"));
        var db = new JdbcTemplate(source);
        var stock = new ToppingStock(db);
        var controller = new ProductVariantController();
        ReflectionTestUtils.setField(controller, "jdbcTemplate", db);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            stock.ensureSchema();
            long orderId = db.queryForObject("""
                    SELECT TOP 1 id FROM dbo.fitfood_orders o WITH (UPDLOCK, HOLDLOCK)
                    WHERE NOT EXISTS (SELECT 1 FROM dbo.fitfood_order_toppings t WHERE t.order_id=o.id)
                    """, Long.class);
            long id = db.queryForObject("""
                    SELECT TOP 1 o.id FROM dbo.food_variant_options o WITH (UPDLOCK, HOLDLOCK)
                    JOIN dbo.food_variant_groups g ON g.id=o.group_id
                    WHERE g.allow_multiple=1 AND o.is_available=1
                    """, Long.class);
            String current = "SELECT stock FROM dbo.food_variant_options WHERE id=?";
            db.update("UPDATE dbo.food_variant_options SET stock=NULL WHERE id=?", id);
            assertTrue(controller.updateStock(id, Map.of("stock", 10)).getStatusCode().is2xxSuccessful());
            var first = new CartItem();
            first.setVariantOptions(id + ":1");
            var second = new CartItem();
            second.setVariantOptions(id + ":1");
            stock.reserve(orderId, Map.of(id, 9));
            assertNull(stock.warningForCart(List.of(first)));
            var warning = stock.warningForCart(List.of(first, second));
            assertTrue(warning.contains("chỉ còn 1 phần"));
            assertTrue(warning.contains("đang chọn 2 phần"));
            first.setQuantity(2);
            assertEquals(warning, stock.warningForCart(List.of(first)));
            stock.release(orderId);
            stock.reserve(orderId, Map.of(id, 6));
            assertEquals(4, db.queryForObject(current, Integer.class, id));
            assertTrue(controller.updateStock(id, Map.of("stock", 15, "previous_stock", 10))
                    .getStatusCode().is4xxClientError());
            assertThrows(IllegalArgumentException.class, () -> stock.reserve(orderId, Map.of(id, 5)));
            assertEquals(4, db.queryForObject(current, Integer.class, id));
            stock.release(orderId);
            stock.release(orderId);
            assertEquals(10, db.queryForObject(current, Integer.class, id));
            assertTrue(controller.updateStock(id, Map.of("stock", 0, "previous_stock", 10))
                    .getStatusCode().is2xxSuccessful());
            assertTrue(stock.warningForCart(List.of(second)).contains("đã hết hàng"));
            assertThrows(IllegalArgumentException.class, () -> stock.reserve(orderId, Map.of(id, 1)));
        });
    }
}
