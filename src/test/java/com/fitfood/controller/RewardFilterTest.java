package com.fitfood.controller;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.fitfood.controller.RewardFilter.*;
import static com.fitfood.controller.RewardReportService.*;
import static org.junit.jupiter.api.Assertions.*;

class RewardFilterTest {
    private final LocalDate first = LocalDate.of(2026, 1, 1);

    private RewardFilter range(LocalDate from, LocalDate to) {
        return new RewardFilter(from, to, null, null, null, false, 0);
    }

    @Test
    void defaultFilterIsPersonalWhenMemberIsGiven() {
        var scope = all().where(7L);
        assertEquals("user_id = ?", scope.sql());
        assertEquals(List.of(7L), scope.params());
        assertFalse(all().filtered());
        assertFalse(all().daily());
    }

    @Test
    void oneSidedDateRanges() {
        var lower = range(first, null).where(9L);
        var upper = range(null, first).where(9L);
        assertTrue(lower.sql().contains("created_at >= ?"));
        assertFalse(lower.sql().contains("created_at < ?"));
        assertEquals(java.sql.Date.valueOf(first), lower.params().get(1));
        assertEquals(java.sql.Date.valueOf(first.plusDays(1)), upper.params().get(1));
    }

    @Test
    void dailyViewHasAtMostThirtyOneDays() {
        assertTrue(range(first, first).daily());
        assertTrue(range(first, first.plusDays(30)).daily());
        assertFalse(range(first, first.plusDays(31)).daily());
    }

    @Test
    void validatesDatesBeforeQuery() {
        assertThrows(IllegalArgumentException.class, () -> range(first, first.minusDays(1)));
        assertThrows(IllegalArgumentException.class, () -> range(null, LocalDate.MAX));
        assertThrows(IllegalArgumentException.class, () -> range(LocalDate.MIN, null));
    }

    @Test
    void usesParametersForEveryFilterValue() {
        var filter = new RewardFilter(first, first, Kind.REDEEM,
                123L, Direction.OUT, true, -100);
        var scope = filter.where(2L);
        assertEquals(List.of(
                2L,
                java.sql.Date.valueOf(first),
                java.sql.Date.valueOf(first.plusDays(1)),
                "REDEEM",
                123L), scope.params());
        assertTrue(scope.sql().contains("points < 0"));
        assertFalse(scope.sql().contains("123"));
        assertTrue(filter.ordering().contains("ASC"));
        assertTrue(filter.filtered());
        assertEquals(0, filter.page());
    }

    @Test
    void adminScopeExcludesEmployeeAndAdmin() {
        var scope = all().where(null);
        assertTrue(scope.sql().contains("role = 'USER'"));
        assertTrue(scope.params().isEmpty());
    }

    @Test
    void invalidOrderId() {
        assertThrows(IllegalArgumentException.class, () ->
                new RewardFilter(null, null, null, 0L, null, true, 1));
    }

    @Test
    void scalesDirectionsAgainstSamePeak() {
        var chart = RewardReportService.scale(List.of(
                new Period(first, 1000, 0),
                new Period(first.plusDays(1), 1, 2000)));
        assertEquals(50, chart.get(0).positive());
        assertEquals(0, chart.get(0).negative());
        assertEquals(1, chart.get(1).positive());
        assertEquals(100, chart.get(1).negative());
        assertEquals(-1999, chart.get(1).period().net());
    }

    @Test
    void emptyChartAndZeroAmounts() {
        assertTrue(RewardReportService.scale(List.of()).isEmpty());
        var bar = RewardReportService.scale(List.of(new Period(first, 0, 0))).get(0);
        assertEquals(0, bar.positive());
        assertEquals(0, bar.negative());
    }

    @Test
    void paginationCoversExactlyOnePartialPage() {
        assertEquals(0, totals(0).pages());
        assertEquals(1, totals(20).pages());
        assertEquals(2, totals(21).pages());
        assertEquals(2, totals(40).pages());
    }

    private Totals totals(long count) {
        return new Totals(count, 0, 0, 0, 0, 0, 0, 0);
    }
}
