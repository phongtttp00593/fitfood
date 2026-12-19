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

    @Test void standardComboNeedsAnExplicitChoice() {
        var combo = offer(0, true);
        assertThrows(IllegalArgumentException.class, () -> ComboService.select(combo, java.util.Map.of(), List.of()));
        assertEquals(combo.price(), ComboService.select(combo, java.util.Map.of(), List.of(0L)).price());
    }

    @Test void validatesOptionsAndChargesForEachPortion() {
        var dishOptions = java.util.Map.of(1L, List.of(new ComboService.Group(3, "Size", true, 1, List.of(
                new ComboService.Choice(7, "L", BigDecimal.valueOf(5000)),
                new ComboService.Choice(8, "M", BigDecimal.ZERO)))));
        var combo = offer(0, true);
        assertThrows(IllegalArgumentException.class, () -> ComboService.select(combo, dishOptions, List.of()));
        assertThrows(IllegalArgumentException.class, () -> ComboService.select(combo, dishOptions, List.of(7L, 8L)));
        assertThrows(IllegalArgumentException.class, () -> ComboService.select(combo, dishOptions, List.of(7L, 9L)));
        var result = ComboService.select(combo, dishOptions, List.of(7L));
        assertEquals(BigDecimal.valueOf(90759), result.price());
        assertEquals("Cơm: L", result.name());
    }

    @Test void toppingQuantityMultipliesByPortionsOfDishInCombo() {
        var choices = List.of(new ComboService.Choice(7, "Trứng", BigDecimal.valueOf(12000), 75));
        var groups = java.util.Map.of(1L, List.of(new ComboService.Group(3, "Topping", false, 2, choices)));
        var result = ComboService.select(offer(0, true), groups, List.of(7L, 7L));
        assertEquals(BigDecimal.valueOf(128759), result.price());
        assertEquals(300, result.calories());
        assertEquals(4, result.toppings().get(7L));
        assertEquals(List.of(7L, 7L), ComboService.optionIds(result.ids()));
        assertEquals(List.of(7L, 8L), ComboService.optionIds("7,8"));
        assertEquals("Cơm: Trứng × 2", result.name());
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
