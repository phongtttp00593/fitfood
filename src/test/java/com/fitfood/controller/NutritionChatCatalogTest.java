package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NutritionChatCatalogTest {
    @Test
    void catalogDistinguishesRegularSaleFlashSaleAndFullPrice() {
        var dishes = List.of(
            new NutritionChatController.Dish(1L, "Salad", "Rau", new BigDecimal("80000"), null,
                    new BigDecimal("100000"), 20, false, "20/12/2026 12:00"),
            new NutritionChatController.Dish(2L, "Cơm", "Gà", new BigDecimal("45000"), null,
                    new BigDecimal("50000"), 10, true, "20/12/2026 13:00"),
            new NutritionChatController.Dish(3L, "Canh", "Rau", new BigDecimal("30000"), null,
                    new BigDecimal("30000"), null, false, null));

        String catalog = NutritionChatController.catalog(dishes);
        assertTrue(catalog.contains("Sale giảm 20% | Giá hiện tại: 80000 VND"));
        assertTrue(catalog.contains("Flash Sale giảm 10% | Giá hiện tại: 45000 VND"));
        assertTrue(catalog.contains("Kết thúc (giờ Việt Nam): 20/12/2026 13:00"));
        assertTrue(catalog.contains("Không có sale đang áp dụng | Giá hiện tại: 30000 VND"));
    }
}
