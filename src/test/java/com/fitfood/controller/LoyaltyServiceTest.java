package com.fitfood.controller;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoyaltyServiceTest {
    @Test
    void keepsUnusedPointsAfterDiscounts() {
        assertEquals(80, LoyaltyService.pointsToApply(9874, BigDecimal.valueOf(80000)));
        assertEquals(80, LoyaltyService.pointsToApply(500, BigDecimal.valueOf(80999)));
        assertEquals(25, LoyaltyService.pointsToApply(25, BigDecimal.valueOf(80000)));
        assertEquals(0, LoyaltyService.pointsToApply(500, BigDecimal.ZERO));
    }

    @Test
    void allowsExactBalanceAndExactFoodValue() {
        assertTrue(LoyaltyService.valid(15, 15, new BigDecimal("15000.00")));
        assertEquals(BigDecimal.valueOf(15000), LoyaltyService.discount(15));
    }

    @Test
    void rejectsOverdraftAndNegativePoints() {
        assertFalse(LoyaltyService.valid(2, 1, BigDecimal.valueOf(5000)));
        assertFalse(LoyaltyService.valid(-1, 1, BigDecimal.valueOf(5000)));
    }

    @Test
    void cannotPayShippingOrExceedRemainingFoodValue() {
        assertFalse(LoyaltyService.valid(1, 20, BigDecimal.ZERO));
        assertFalse(LoyaltyService.valid(5, 20, BigDecimal.valueOf(4999)));
        assertFalse(LoyaltyService.valid(Long.MAX_VALUE, Long.MAX_VALUE, BigDecimal.TEN));
    }
}
