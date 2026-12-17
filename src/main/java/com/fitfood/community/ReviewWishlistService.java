package com.fitfood.community;

import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ReviewWishlistService {

    public record RatingSummary(double avg, int count) {
        public String formattedAvg() {
            return BigDecimal.valueOf(avg).setScale(1, RoundingMode.HALF_UP).toPlainString();
        }
    }

    public record ReviewView(long id, String customerName, int rating, String comment, LocalDateTime createdAt) {}

    private final JdbcTemplate jdbc;

    public ReviewWishlistService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void ensureTables() {
        jdbc.execute("""
            IF OBJECT_ID('dbo.fitfood_reviews', 'U') IS NULL
            CREATE TABLE dbo.fitfood_reviews (
                id BIGINT IDENTITY(1,1) PRIMARY KEY,
                user_id BIGINT NOT NULL,
                product_id BIGINT NOT NULL,
                rating INT NOT NULL CHECK (rating BETWEEN 1 AND 5),
                comment NVARCHAR(600) NOT NULL,
                created_at DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
                CONSTRAINT UQ_fitfood_reviews_user_product UNIQUE (user_id, product_id)
            )
            """);
        jdbc.execute("""
            IF OBJECT_ID('dbo.fitfood_wishlist', 'U') IS NULL
            CREATE TABLE dbo.fitfood_wishlist (
                id BIGINT IDENTITY(1,1) PRIMARY KEY,
                user_id BIGINT NOT NULL,
                product_id BIGINT NOT NULL,
                created_at DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
                CONSTRAINT UQ_fitfood_wishlist_user_product UNIQUE (user_id, product_id)
            )
            """);
    }

    public Map<Long, RatingSummary> ratingSummaries() {
        Map<Long, RatingSummary> map = new HashMap<>();
        jdbc.query("""
            SELECT product_id,
                   AVG(CAST(rating AS FLOAT)) AS avg_rating,
                   COUNT(*) AS review_count
            FROM dbo.fitfood_reviews
            GROUP BY product_id
            """, rs -> {
            map.put(
                    rs.getLong("product_id"),
                    new RatingSummary(rs.getDouble("avg_rating"), rs.getInt("review_count"))
            );
        });
        return map;
    }

    public RatingSummary productRatingSummary(long productId) {
        List<RatingSummary> rows = jdbc.query("""
            SELECT COALESCE(AVG(CAST(rating AS FLOAT)), 0) AS avg_rating,
                   COUNT(*) AS review_count
            FROM dbo.fitfood_reviews
            WHERE product_id = ?
            """,
                (rs, rowNum) -> new RatingSummary(rs.getDouble("avg_rating"), rs.getInt("review_count")),
                productId);
        return rows.isEmpty() ? new RatingSummary(0, 0) : rows.get(0);
    }

    public List<ReviewView> productReviews(long productId) {
        return jdbc.query("""
            SELECT r.id,
                   COALESCE(NULLIF(LTRIM(RTRIM(u.full_name)), N''), u.email) AS customer_name,
                   r.rating,
                   r.comment,
                   r.created_at
            FROM dbo.fitfood_reviews r
            JOIN dbo.fitfood_users u ON u.id = r.user_id
            WHERE r.product_id = ?
            ORDER BY r.created_at DESC, r.id DESC
            """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("created_at");
                    return new ReviewView(
                            rs.getLong("id"),
                            rs.getString("customer_name"),
                            rs.getInt("rating"),
                            rs.getString("comment"),
                            ts == null ? null : ts.toLocalDateTime()
                    );
                },
                productId);
    }

    public boolean canUserReviewProduct(Long userId, long productId) {
        if (userId == null) return false;
        Integer count = jdbc.queryForObject("""
            SELECT COUNT(*)
            FROM dbo.fitfood_orders o
            JOIN dbo.fitfood_order_items oi ON oi.order_id = o.id
            WHERE o.user_id = ?
              AND o.status = N'Hoàn thành'
              AND oi.product_id = ?
            """, Integer.class, userId, productId);
        return count != null && count > 0;
    }

    public void saveReview(long userId, long productId, int rating, String comment) {
        if (rating < 1 || rating > 5) {
            throw new IllegalArgumentException("Số sao đánh giá phải từ 1 đến 5.");
        }
        String text = comment == null ? "" : comment.strip();
        if (text.isEmpty() || text.length() > 600) {
            throw new IllegalArgumentException("Vui lòng nhập nhận xét (tối đa 600 ký tự).");
        }
        if (!canUserReviewProduct(userId, productId)) {
            throw new IllegalStateException("Chỉ khách đã mua và hoàn thành món này mới có thể đánh giá.");
        }
        int updated = jdbc.update("""
            UPDATE dbo.fitfood_reviews
            SET rating = ?, comment = ?, created_at = SYSUTCDATETIME()
            WHERE user_id = ? AND product_id = ?
            """, rating, text, userId, productId);
        if (updated == 0) {
            jdbc.update("""
                INSERT INTO dbo.fitfood_reviews (user_id, product_id, rating, comment)
                VALUES (?, ?, ?, ?)
                """, userId, productId, rating, text);
        }
    }

    public Set<Long> wishlistProductIds(Long userId) {
        if (userId == null) return Set.of();
        return new HashSet<>(jdbc.queryForList(
                "SELECT product_id FROM dbo.fitfood_wishlist WHERE user_id = ?",
                Long.class,
                userId));
    }

    public boolean toggleWishlist(long userId, long productId) {
        int deleted = jdbc.update(
                "DELETE FROM dbo.fitfood_wishlist WHERE user_id = ? AND product_id = ?",
                userId, productId);
        if (deleted > 0) {
            return false;
        }
        jdbc.update(
                "INSERT INTO dbo.fitfood_wishlist (user_id, product_id) VALUES (?, ?)",
                userId, productId);
        return true;
    }
}
