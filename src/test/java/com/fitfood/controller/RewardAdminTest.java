package com.fitfood.controller;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.fitfood.controller.RewardAdminService.*;

class RewardAdminTest {
    private Adjustment request(long amount, String reason) {
        return new Adjustment(amount, reason, UUID.randomUUID(), 100);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 10001, -10001, Long.MIN_VALUE, Long.MAX_VALUE})
    void invalidAmounts(long amount) {
        assertThrows(IllegalArgumentException.class, () -> request(amount, "Đối soát"));
    }

    @Test
    void requiresUsefulReason() {
        assertThrows(IllegalArgumentException.class, () -> request(1, null));
        assertThrows(IllegalArgumentException.class, () -> request(1, "    abc   "));
        assertThrows(IllegalArgumentException.class, () -> request(1, "a".repeat(251)));
        assertEquals("Đối soát", request(1, " Đối soát ").reason());
    }

    @Test
    void preventsOverdraft() {
        assertDoesNotThrow(() -> request(-100, "Đối soát").validateBalance(100));
        assertThrows(IllegalArgumentException.class,
                () -> request(-101, "Đối soát").validateBalance(100));
    }

    @Test
    void rejectsStaleBalance() {
        assertThrows(IllegalArgumentException.class,
                () -> request(10, "Đối soát").validateBalance(120));
    }

    @Test
    void sortsOnlyByKnownColumns() {
        Search search = new Search("   Hoa  ", null, -5, "unexpected");
        assertEquals("balance DESC", search.ordering());
        assertEquals(0, search.page());
        assertEquals("Hoa", search.query());
        assertEquals(0, search.lower());
        assertEquals(Long.MAX_VALUE, search.upper());
    }

    @Test
    void tierSearchUsesHalfOpenRange() {
        Search search = new Search(null, RewardTier.SILVER, 1, "name");
        assertEquals(100, search.lower());
        assertEquals(300, search.upper());
        assertEquals("full_name ASC", search.ordering());
    }
}
