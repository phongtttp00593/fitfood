package com.fitfood.promotion;

import com.fitfood.category.CartItem;
import com.fitfood.category.Product;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CampaignServiceTest {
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
