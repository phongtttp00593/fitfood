package com.fitfood.promotion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PromotionTypeTest {
    @Test
    void existingPromotionsRemainFoodDiscounts() {
        Promotion promotion = new Promotion();
        promotion.setPromotionType(null);
        promotion.setPercentDiscount(new BigDecimal("10"));
        assertEquals("FOOD", promotion.getPromotionType());
        assertEquals(0, promotion.calculateDiscount(new BigDecimal("50000"))
                .compareTo(new BigDecimal("5000")));
    }

    @Test
    void freeShippingDoesNotDiscountFood() {
        Promotion promotion = new Promotion();
        promotion.setPromotionType("FREE_SHIPPING");
        promotion.setPercentDiscount(new BigDecimal("10"));
        assertTrue(promotion.isFreeShipping());
        assertEquals(0, promotion.calculateDiscount(new BigDecimal("50000")).signum());
    }
}
