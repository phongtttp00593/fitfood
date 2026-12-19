package com.fitfood.promotion;

import jakarta.annotation.PostConstruct;
import java.util.HashSet;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class PromotionUsageService {
    private final JdbcTemplate jdbc;

    public PromotionUsageService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void initialize() {
        jdbc.execute("""
            IF OBJECT_ID('dbo.fitfood_promotion_usage', 'U') IS NULL
            BEGIN
                CREATE TABLE dbo.fitfood_promotion_usage (
                    user_id bigint NOT NULL,
                    promotion_id bigint NOT NULL,
                    used_at datetime2 NOT NULL DEFAULT SYSDATETIME(),
                    PRIMARY KEY (user_id, promotion_id)
                );
                INSERT INTO dbo.fitfood_promotion_usage (user_id, promotion_id)
                SELECT DISTINCT o.user_id, o.promotion_id FROM dbo.fitfood_orders o
                WHERE o.user_id IS NOT NULL AND o.promotion_id IS NOT NULL AND o.status <> N'Đã hủy'
                  AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_payments p WHERE p.order_id = o.id
                      AND p.payment_method = N'VNPAY' AND p.status <> N'Đã thanh toán');
            END
            """);
        Integer needsMigration = jdbc.queryForObject(
                "SELECT CASE WHEN COL_LENGTH('dbo.fitfood_promotion_usage', 'order_id') IS NULL THEN 1 ELSE 0 END", Integer.class);
        if (Integer.valueOf(1).equals(needsMigration)) {
            jdbc.execute("ALTER TABLE dbo.fitfood_promotion_usage ADD order_id bigint NULL");
            jdbc.update("""
                UPDATE u SET order_id = (
                    SELECT MAX(o.id) FROM dbo.fitfood_orders o
                    WHERE o.user_id = u.user_id AND o.promotion_id = u.promotion_id
                      AND o.status <> N'Đã hủy'
                      AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_payments p WHERE p.order_id = o.id
                          AND p.payment_method = N'VNPAY' AND p.status <> N'Đã thanh toán'))
                FROM dbo.fitfood_promotion_usage u
                """);
            jdbc.update("""
                DELETE u FROM dbo.fitfood_promotion_usage u
                WHERE u.order_id IS NULL AND EXISTS (
                    SELECT 1 FROM dbo.fitfood_orders o
                    WHERE o.user_id = u.user_id AND o.promotion_id = u.promotion_id
                      AND (o.status = N'Đã hủy' OR EXISTS (
                          SELECT 1 FROM dbo.fitfood_payments p WHERE p.order_id = o.id
                            AND p.payment_method = N'VNPAY' AND p.status <> N'Đã thanh toán')))
                """);
        }
        jdbc.execute("""
            IF COL_LENGTH('dbo.fitfood_promotion_usage', 'usage_count') IS NULL
            ALTER TABLE dbo.fitfood_promotion_usage ADD usage_count INT NOT NULL CONSTRAINT DF_ff_promo_usage_count DEFAULT (1);
            IF COL_LENGTH('dbo.fitfood_promotion_usage', 'extra_uses') IS NULL
            ALTER TABLE dbo.fitfood_promotion_usage ADD extra_uses INT NOT NULL CONSTRAINT DF_ff_promo_usage_extra DEFAULT (0);
            """);
        jdbc.update("""
            DELETE u FROM dbo.fitfood_promotion_usage u
            JOIN dbo.fitfood_payments p ON p.order_id = u.order_id
            WHERE p.payment_method = N'VNPAY' AND p.status <> N'Đã thanh toán'
            """);
    }

    public Set<Long> usedPromotionIds(long userId) {
        return new HashSet<>(jdbc.queryForList(
                """
                SELECT promotion_id
                FROM dbo.fitfood_promotion_usage
                WHERE user_id = ?
                  AND COALESCE(usage_count, 1) >= 1 + COALESCE(extra_uses, 0)
                """, Long.class, userId));
    }

    public boolean hasUsed(long userId, long promotionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT CASE WHEN EXISTS (
                    SELECT 1
                    FROM dbo.fitfood_promotion_usage
                    WHERE user_id = ? AND promotion_id = ?
                      AND COALESCE(usage_count, 1) >= 1 + COALESCE(extra_uses, 0)
                ) THEN CAST(1 AS bit) ELSE CAST(0 AS bit) END
                """,
                Boolean.class, userId, promotionId));
    }

    // Serialize check and insert for this user until the checkout transaction commits.
    public void lockUser(long userId) {
        jdbc.queryForObject("SELECT id FROM dbo.fitfood_users WITH (UPDLOCK, HOLDLOCK) WHERE id = ?", Long.class, userId);
    }

    public void recordUsage(long userId, long promotionId, long orderId) {
        int updated = jdbc.update("""
                UPDATE dbo.fitfood_promotion_usage
                SET usage_count = COALESCE(usage_count, 1) + 1,
                    order_id = ?,
                    used_at = SYSDATETIME()
                WHERE user_id = ? AND promotion_id = ?
                """, orderId, userId, promotionId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO dbo.fitfood_promotion_usage (user_id, promotion_id, order_id, usage_count, extra_uses)
                    VALUES (?, ?, ?, 1, 0)
                    """, userId, promotionId, orderId);
        }
    }

    public void releaseForOrder(long orderId) {
        int decremented = jdbc.update("""
                UPDATE dbo.fitfood_promotion_usage
                SET usage_count = usage_count - 1
                WHERE order_id = ? AND COALESCE(usage_count, 1) > 1
                """, orderId);
        if (decremented == 0) {
            jdbc.update("DELETE FROM dbo.fitfood_promotion_usage WHERE order_id = ?", orderId);
        }
    }

    public void recordPaidOrder(long orderId) {
        var orders = jdbc.queryForList("SELECT user_id, promotion_id FROM dbo.fitfood_orders WHERE id = ? AND status <> N'Đã hủy'", orderId);
        if (orders.isEmpty() || orders.get(0).get("promotion_id") == null) return;
        long userId = ((Number) orders.get(0).get("user_id")).longValue();
        long promotionId = ((Number) orders.get(0).get("promotion_id")).longValue();
        lockUser(userId);
        if (!hasUsed(userId, promotionId)) recordUsage(userId, promotionId, orderId);
    }
}
