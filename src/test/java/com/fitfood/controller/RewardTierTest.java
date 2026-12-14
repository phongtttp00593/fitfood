package com.fitfood.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.fitfood.controller.RewardTier.*;
import static org.junit.jupiter.api.Assertions.*;

class RewardTierTest {
    @ParameterizedTest
    @CsvSource({
            "0,BRONZE,100,0",
            "1,BRONZE,99,1",
            "99,BRONZE,1,99",
            "100,SILVER,200,0",
            "200,SILVER,100,50",
            "299,SILVER,1,99",
            "300,GOLD,300,0",
            "450,GOLD,150,50",
            "599,GOLD,1,99",
            "600,DIAMOND,0,100",
            "9999,DIAMOND,0,100"
    })
    void progressAtBoundaries(long points, RewardTier tier, long missing, int percent) {
        var progress = progress(points);
        assertEquals(tier, progress.current());
        assertEquals(missing, progress.missing());
        assertEquals(percent, progress.percent());
        assertEquals(missing * 10000, progress.remainingFoodValue().longValueExact());
        assertEquals(1, progress.milestones().stream().filter(Milestone::current).count());
    }

    @Test
    void membersKeepEarlierBenefits() {
        assertTrue(GOLD.includes(SILVER));
        assertTrue(GOLD.includes(GOLD));
        assertFalse(GOLD.includes(DIAMOND));
        assertTrue(DIAMOND.includes(BRONZE));
    }

    @Test
    void rejectsNegativeLifetime() {
        assertThrows(IllegalArgumentException.class, () -> progress(-1));
    }

    @Test
    void capsProgressAtLastTier() {
        var result = progress(Long.MAX_VALUE);
        assertNull(result.next());
        assertEquals(100, result.percent());
        assertTrue(result.milestones().stream().allMatch(Milestone::unlocked));
    }
}
