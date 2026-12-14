package com.fitfood.controller;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Local integration tests. Run after installing db/loyalty.sql with
 * -Dfitfood.testRewards=true. Requires an active admin and two active customers.
 * Every test rolls back its writes. SQL Server still advances identity values.
 */
@EnabledIfSystemProperty(named = "fitfood.testRewards", matches = "true")
class RewardDatabaseTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private RewardAdminService admin;
    private LoyaltyService loyalty;
    private RewardVoucherService vouchers;
    private RewardReportService reports;
    private String operator;
    private long user;
    private long other;

    @BeforeEach
    void connectToLocalFitfood() throws IOException {
        Properties config = new Properties();
        try (var stream = new ClassPathResource("application.properties").getInputStream()) {
            config.load(stream);
        }
        String url = config.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:sqlserver://localhost:1433;databaseName=FITFOOD;"));
        var dataSource = new DriverManagerDataSource(
                url,
                config.getProperty("spring.datasource.username"),
                config.getProperty("spring.datasource.password"));
        jdbc = new JdbcTemplate(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        loyalty = new LoyaltyService(jdbc);
        admin = new RewardAdminService(jdbc, loyalty);
        vouchers = new RewardVoucherService(jdbc, loyalty);
        reports = new RewardReportService(jdbc);
        operator = jdbc.queryForObject("""
                SELECT TOP 1 email FROM dbo.fitfood_users
                WHERE role = 'ADMIN' AND enabled = 1 ORDER BY id
                """, String.class);
        var ids = jdbc.queryForList("""
                SELECT TOP 2 id FROM dbo.fitfood_users
                WHERE role = 'USER' AND enabled = 1 ORDER BY id
                """, Long.class);
        assertEquals(2, ids.size());
        user = ids.get(0);
        other = ids.get(1);
    }

    private void rollback(Consumer<Long> test) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            long balance = loyalty.balance(user);
            test.accept(balance);
        });
    }

    private RewardAdminService.Adjustment change(long balance, long amount) {
        return new RewardAdminService.Adjustment(
                amount,
                "Kiểm thử tự động",
                UUID.randomUUID(),
                balance);
    }

    @Test
    void adjustmentIsAuditedOnceAndCannotPromoteMember() {
        rollback(before -> {
            long earned = loyalty.progress(user).earned();
            var request = change(before, 125);
            assertTrue(admin.adjust(operator, user, request));
            assertFalse(admin.adjust(operator, user, request));
            assertEquals(before + 125, loyalty.balance(user));
            assertEquals(earned, loyalty.progress(user).earned());
            assertEquals(before + 125, admin.member(user).balance());
            assertEquals(125L, admin.audit(user, 0).get(0).get("points"));
            assertThrows(IllegalArgumentException.class, () ->
                    admin.adjust(operator, user, change(before, 5)));
        });
    }

    @Test
    void ordinaryMemberCannotAdjustAnotherAccount() {
        rollback(before -> {
            String email = admin.member(other).email();
            assertThrows(IllegalArgumentException.class, () ->
                    admin.adjust(email, user, change(before, 10)));
            assertEquals(before, loyalty.balance(user));
        });
    }

    @Test
    void searchIncludesCustomerAndTotals() {
        rollback(before -> {
            var member = admin.member(user);
            var results = admin.members(new RewardAdminService.Search(
                    member.email(), member.tier(), 0, "balance"));
            assertTrue(results.contains(member));
            assertFalse(admin.members(new RewardAdminService.Search(
                    "", null, 0, "name")).isEmpty());
            assertTrue(((Number) admin.totals().get("members_count")).longValue() >= 2);
        });
    }

    @Test
    void purchaseIsIdempotentAndReturnIsPrivate() {
        rollback(before -> {
            admin.adjust(operator, user, change(before, 20));
            UUID requestId = UUID.randomUUID();
            assertTrue(vouchers.exchange(user, RewardVoucher.STARTER, requestId));
            assertFalse(vouchers.exchange(user, RewardVoucher.STARTER, requestId));
            assertEquals(before + 11, loyalty.balance(user));
            long ticket = latestTicket();
            assertFalse(vouchers.giveBack(other, ticket));
            assertThrows(IllegalArgumentException.class, () ->
                    vouchers.quote(other, ticket, BigDecimal.valueOf(80000)));
            assertTrue(vouchers.giveBack(user, ticket));
            assertFalse(vouchers.giveBack(user, ticket));
            assertEquals(before + 20, loyalty.balance(user));
            assertTrue(vouchers.archived(user, 0).stream()
                    .anyMatch(item -> item.id() == ticket && item.returned()));
        });
    }

    private long latestTicket() {
        return vouchers.available(user).stream()
                .mapToLong(RewardVoucher.Ticket::id)
                .max().orElseThrow();
    }

    private long order() {
        return jdbc.queryForObject("""
                INSERT dbo.fitfood_orders(user_id, subtotal, discount, total)
                VALUES (?, 80000, 15000, 65000);
                SELECT CAST(SCOPE_IDENTITY() AS BIGINT)
                """, Long.class, user);
    }

    @Test
    void cancelReturnsBothTicketAndDirectPoints() {
        rollback(before -> {
            admin.adjust(operator, user, change(before, 25));
            vouchers.exchange(user, RewardVoucher.STARTER, UUID.randomUUID());
            long ticket = latestTicket();
            BigDecimal food = BigDecimal.valueOf(80000);
            assertEquals(BigDecimal.valueOf(10000), vouchers.quote(user, ticket, food));
            assertTrue(loyalty.canRedeem(user, 5, food.subtract(BigDecimal.valueOf(10000))));
            long order = order();
            vouchers.apply(user, ticket, order);
            loyalty.redeem(user, order, 5);
            assertEquals(before + 11, loyalty.balance(user));
            assertThrows(IllegalArgumentException.class, () -> vouchers.quote(user, ticket, food));
            jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Đã hủy' WHERE id = ?", order);
            assertEquals(before + 16, loyalty.balance(user));
            assertTrue(vouchers.giveBack(user, ticket));
            assertEquals(before + 25, loyalty.balance(user));
        });
    }

    @Test
    void orderFilterAndCsvCannotCrossAccounts() {
        rollback(before -> {
            long id = order();
            jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Hoàn thành' WHERE id = ?", id);
            var filter = new RewardFilter(null, null, RewardFilter.Kind.EARN,
                    id, RewardFilter.Direction.IN, false, 0);
            var report = reports.report(user, filter);
            assertEquals(1, report.totals().count());
            assertEquals(6, report.totals().earned());
            assertEquals(6, report.totals().net());
            assertEquals(100, report.bars().get(0).positive());
            assertEquals(1, report.breakdown().size());
            assertEquals(0, reports.report(other, filter).totals().count());
            assertEquals(1, reports.report(null, filter).totals().people());
            assertEquals(before + 6, loyalty.balance(user));
            assertTrue(csv(user, filter).contains("Đơn #" + id));
            assertFalse(csv(other, filter).contains("Đơn #" + id));
            assertTrue(csv(null, filter).contains("Mã khách hàng"));
        });
    }

    private String csv(Long member, RewardFilter filter) {
        var writer = new StringWriter();
        try {
            reports.export(member, filter, writer);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
        return writer.toString();
    }

    @Test
    void dailyRangeIncludesEndDateAndAllPages() {
        rollback(before -> {
            LocalDate day = LocalDate.of(2001, 1, 2);
            for (int index = 0; index < 21; index++) {
                jdbc.update("""
                        INSERT dbo.fitfood_point_adjustments
                            (user_id, admin_id, request_id, points, reason, created_at)
                        SELECT ?, id, NEWID(), 1, N'Kiểm thử phân trang', '2001-01-02T23:59:59'
                        FROM dbo.fitfood_users WHERE email = ?
                        """, user, operator);
            }
            var first = new RewardFilter(day, day, null, null, null, false, 0);
            var second = new RewardFilter(day, day, null, null, null, false, 1);
            var previous = new RewardFilter(day.minusDays(1), day.minusDays(1),
                    null, null, null, false, 0);
            var result = reports.report(user, first);
            assertEquals(21, result.totals().count());
            assertEquals(20, result.events().size());
            assertTrue(result.more());
            assertEquals(1, reports.report(user, second).events().size());
            assertEquals(0, reports.report(user, previous).totals().count());
            assertEquals(day, result.bars().get(0).period().start());
            assertEquals(22, csv(user, first).lines().count());
        });
    }
}
