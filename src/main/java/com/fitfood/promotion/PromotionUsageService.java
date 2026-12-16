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
                SELECT DISTINCT user_id, promotion_id FROM dbo.fitfood_orders
                WHERE user_id IS NOT NULL AND promotion_id IS NOT NULL AND status <> N'Đã hủy';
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
                      AND o.status <> N'Đã hủy')
                FROM dbo.fitfood_promotion_usage u
                """);
            jdbc.update("""
                DELETE u FROM dbo.fitfood_promotion_usage u
                WHERE u.order_id IS NULL AND EXISTS (
                    SELECT 1 FROM dbo.fitfood_orders o
                    WHERE o.user_id = u.user_id AND o.promotion_id = u.promotion_id
                      AND o.status = N'Đã hủy')
                """);
        }
    }

    public Set<Long> usedPromotionIds(long userId) {
        return new HashSet<>(jdbc.queryForList(
                "SELECT promotion_id FROM dbo.fitfood_promotion_usage WHERE user_id = ?", Long.class, userId));
    }

    public boolean hasUsed(long userId, long promotionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM dbo.fitfood_promotion_usage WHERE user_id = ? AND promotion_id = ?) THEN CAST(1 AS bit) ELSE CAST(0 AS bit) END",
                Boolean.class, userId, promotionId));
    }

    // Serialize check and insert for this user until the checkout transaction commits.
    public void lockUser(long userId) {
        jdbc.queryForObject("SELECT id FROM dbo.fitfood_users WITH (UPDLOCK, HOLDLOCK) WHERE id = ?", Long.class, userId);
    }

    public void recordUsage(long userId, long promotionId, long orderId) {
        jdbc.update("INSERT INTO dbo.fitfood_promotion_usage (user_id, promotion_id, order_id) VALUES (?, ?, ?)", userId, promotionId, orderId);
    }

    public void releaseForOrder(long orderId) {
        jdbc.update("DELETE FROM dbo.fitfood_promotion_usage WHERE order_id = ?", orderId);
    }
}
