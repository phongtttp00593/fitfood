package com.fitfood.combo;

import static org.junit.jupiter.api.Assertions.*;
import com.fitfood.combo.ComboService.Dish;
import com.fitfood.combo.ComboService.Offer;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComboServiceTest {
    private final LocalDateTime start = LocalDateTime.of(2026, 12, 1, 8, 0);
    private final LocalDateTime end = start.plusDays(1);

    private Offer offer(int sold, boolean enabled) {
        return new Offer(1, "Trưa", 15, start, end, 10, sold, enabled, false, List.of(
                new Dish(1, "Cơm", new BigDecimal("40000"), 7, 2, null),
                new Dish(2, "Canh", new BigDecimal("15010"), 12, 1, null)));
    }

    @Test void discountsWholeBasketAndRoundsOnce() {
        assertEquals(new BigDecimal("95010"), offer(0,true).total());
        assertEquals(new BigDecimal("80759"), offer(0,true).price());
    }

    @Test void respectsBothIngredientStockAndQuota() {
        assertEquals(3, offer(0,true).available());
        assertEquals(1, offer(9,true).available());
        assertEquals(0, offer(10,true).available());
    }

    @Test void includesStartAndExcludesEnd() {
        assertFalse(offer(0,true).inWindow(start.minusSeconds(1)));
        assertTrue(offer(0,true).inWindow(start));
        assertFalse(offer(0,true).inWindow(end));
        assertFalse(offer(0,false).inWindow(start));
    }
}
