package com.fitfood.promotion;

import com.fitfood.category.CartItem;
import com.fitfood.category.Product;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CampaignServiceTest {
    @Test
    void rejectsFlashSalesLongerThanOneHour() {
        CampaignService service = new CampaignService(null);
        var start = LocalDateTime.of(2026, 12, 20, 10, 0);
        var error = assertThrows(IllegalArgumentException.class,
                () -> service.save(null, "Flash Sale", 20, start, start.plusHours(1).plusMinutes(1),
                        true, false, Set.of(5L)));
        assertTrue(error.getMessage().contains("tối đa 1 tiếng"));
    }

    @Test
    void rejectsConflictsForDishesAndCategoriesAndExcludesTheEditedCampaign() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        CampaignService service = new CampaignService(db) {
            @Override public List<Target> options(boolean category) {
                return List.of(new Target(5, "Món", 10));
            }
        };
        var start = LocalDateTime.of(2026, 12, 20, 10, 0);
        var end = start.plusHours(1);
        when(db.queryForObject(anyString(), eq(Integer.class), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        for (boolean category : List.of(false, true)) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> service.save(7L, "Sale", 20, start, end, false, category, Set.of(5L)));
            assertTrue(error.getMessage().contains("đợt sale hoặc flash sale khác"));
            verify(db).queryForObject(anyString(), eq(Integer.class), eq(category), eq(5L),
                    eq(category), eq(5L), eq(end), eq(start), eq(7L));
        }
        verify(db, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void discountOnlyBasePriceAndRestoreAfterExpiry() {
        Product dish = new Product();
        dish.setId(5L);
        CartItem item = new CartItem();
        item.setProduct(dish);
        item.setUnitPrice(BigDecimal.valueOf(75000));
        var deal = new CampaignService.Deal("Trưa", 20, true, 1, BigDecimal.valueOf(65000));
        CampaignService campaigns = new CampaignService(null) {
            public Map<Long, Deal> active() { return Map.of(5L, deal); }
        };
        campaigns.priceItems(List.of(item));
        campaigns.priceItems(List.of(item));
        assertEquals(BigDecimal.valueOf(62000), item.getUnitPrice());
        item.setDeal(null);
        assertEquals(BigDecimal.valueOf(75000), item.getUnitPrice());
        item.setMealPlanName("Tuần");
        campaigns.priceItems(List.of(item));
        assertEquals(BigDecimal.valueOf(75000), item.getUnitPrice());
        item.setMealPlanName(null);
        item.setCombo(2L, "Combo");
        campaigns.priceItems(List.of(item));
        assertEquals(BigDecimal.valueOf(75000), item.getUnitPrice());
    }
}
