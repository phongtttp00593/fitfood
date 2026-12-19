package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VariantPricingTest {
    private final List<VariantPricing.Option> choices = List.of(
            new VariantPricing.Option(1, false, 1, 1, "S", BigDecimal.valueOf(-10000), -90, false),
            new VariantPricing.Option(2, true, 2, 2, "Trứng", BigDecimal.valueOf(12000), 75, false),
            new VariantPricing.Option(2, true, 2, 3, "Bơ", BigDecimal.valueOf(18000), 80, false),
            new VariantPricing.Option(2, true, 2, 4, "Sốt", BigDecimal.valueOf(8000), 60, false));

    @Test void chargesEveryServingButLimitsDistinctToppings() {
        var result = VariantPricing.calculate(choices, Map.of(3L, 1, 2L, 2));
        assertEquals(230, result.calories());
        assertEquals(BigDecimal.valueOf(42000), result.extraPrice());
        assertEquals("Trứng × 2 • Bơ", result.name());
        assertEquals("2:2,3:1", result.options());
        assertThrows(IllegalArgumentException.class,
                () -> VariantPricing.calculate(choices, Map.of(2L, 1, 3L, 1, 4L, 1)));
    }

    @Test void cannotSubmitWithoutARequiredChoice() {
        var required = new VariantPricing.Option(1, false, 1, 5, "M", BigDecimal.ZERO, 0, true);
        assertThrows(IllegalArgumentException.class, () -> VariantPricing.calculate(List.of(required), Map.of()));
    }

    @Test void handlesNegativeAdjustmentsAndRejectsInvalidOptions() {
        var result = VariantPricing.calculate(choices, Map.of(1L, 1, 2L, 2));
        assertEquals(60, result.calories());
        assertEquals(BigDecimal.valueOf(14000), result.extraPrice());
        assertThrows(IllegalArgumentException.class, () -> VariantPricing.calculate(choices, Map.of(1L, 2)));
        assertThrows(IllegalArgumentException.class, () -> VariantPricing.calculate(choices, Map.of(9L, 1)));
        var pricing = new VariantPricing(null);
        for (String invalid : List.of("2:0", "2:-1", "2:2", "2:51", "2:1,2:1", "2:1.5"))
            assertThrows(IllegalArgumentException.class, () -> pricing.resolve(1, invalid));
    }
}
