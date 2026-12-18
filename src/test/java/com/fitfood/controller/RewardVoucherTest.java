package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.*;

class RewardVoucherTest {
    @Test
    void cannotCombineTicketWithAnyPromotion() {
        assertTrue(RewardVoucher.conflictsWithPromotion(42L, " TEST10 "));
        assertTrue(RewardVoucher.conflictsWithPromotion(42L, "FREESHIP"));
        assertFalse(RewardVoucher.conflictsWithPromotion(42L, " "));
        assertFalse(RewardVoucher.conflictsWithPromotion(42L, null));
        assertFalse(RewardVoucher.conflictsWithPromotion(null, "TEST10"));
    }

    private RewardVoucher.Ticket ticket(Long orderId, boolean returned) {
        return new RewardVoucher.Ticket(
                1, "Bữa sáng", 9, 10000, 60000,
                "14/12/2026", orderId, returned);
    }

    @ParameterizedTest
    @EnumSource(RewardVoucher.class)
    void exchangeIsWorthMoreThanDirectRedemption(RewardVoucher offer) {
        assertTrue(offer.amount > offer.cost * 1000L);
        assertTrue(offer.amount <= offer.minimum);
    }

    @ParameterizedTest
    @EnumSource(RewardVoucher.class)
    void checksExactCost(RewardVoucher offer) {
        assertDoesNotThrow(() -> offer.check(offer.tier, offer.cost));
        assertThrows(IllegalArgumentException.class, () ->
                offer.check(RewardTier.DIAMOND, offer.cost - 1));
    }

    @Test
    void cannotSkipRequiredTier() {
        assertThrows(IllegalArgumentException.class, () ->
                RewardVoucher.GOLD.check(RewardTier.SILVER, 1000));
    }

    @Test
    void showsOnlyAffordableAndUnlockedAsAvailable() {
        var options = RewardVoucher.catalogue(RewardTier.BRONZE, 10);
        assertEquals(List.of(RewardVoucher.STARTER), options.stream()
                .filter(RewardVoucher.Offer::available)
                .map(RewardVoucher.Offer::voucher)
                .toList());
        assertEquals(options.size(), options.stream()
                .map(RewardVoucher.Offer::requestId)
                .distinct().count());
    }

    @Test
    void rejectsUsedVoucher() {
        assertThrows(IllegalArgumentException.class, () ->
                ticket(90L, false).discount(BigDecimal.valueOf(70000)));
    }

    @Test
    void rejectsReturnedVoucher() {
        assertThrows(IllegalArgumentException.class, () ->
                ticket(null, true).discount(BigDecimal.valueOf(70000)));
    }

    @Test
    void minimumUsesPostPromotionValue() {
        var voucher = ticket(null, false);
        assertThrows(IllegalArgumentException.class, () ->
                voucher.discount(new BigDecimal("59999.99")));
        assertEquals(BigDecimal.valueOf(10000),
                voucher.discount(new BigDecimal("60000.00")));
    }

    @Test
    void directRedemptionCannotExceedAmountAfterVoucher() {
        var voucher = ticket(null, false);
        var order = BigDecimal.valueOf(60000);
        var remaining = order.subtract(voucher.discount(order));
        assertTrue(LoyaltyService.valid(50, 100, remaining));
        assertFalse(LoyaltyService.valid(51, 100, remaining));
    }
}
