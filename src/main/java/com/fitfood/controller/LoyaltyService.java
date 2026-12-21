package com.fitfood.controller;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoyaltyService {
    private final JdbcTemplate jdbc;

    public LoyaltyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void initialize() throws IOException {
        String sql = new ClassPathResource("db/loyalty.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        for (String batch : sql.split("(?m)^GO\\r?$")) {
            jdbc.execute(batch);
        }
    }

    // Tính hạng từ điểm tích lũy và các lần admin cộng điểm.
    public RewardTier.Progress progress(long userId) {
        long lifetime = jdbc.queryForObject("""
                SELECT COALESCE(SUM(points), 0)
                FROM dbo.fitfood_point_events
                WHERE user_id = ? AND (kind = 'EARN' OR (kind = 'ADJUST' AND points > 0))
                """, Long.class, userId);
        return RewardTier.progress(lifetime);
    }

    // Tính số dư có thể sử dụng từ các giao dịch cộng và trừ điểm.
    public long balance(long userId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(points), 0)
                FROM dbo.fitfood_point_events WHERE user_id = ?
                """, Long.class, userId);
    }

    // Lấy lịch sử giao dịch điểm theo trang.
    public List<Map<String, Object>> history(long userId, int page) {
        return jdbc.queryForList("""
                SELECT order_id, points, kind,
                       FORMAT(created_at, 'dd/MM/yyyy HH:mm') AS event_time
                FROM dbo.fitfood_point_events WHERE user_id = ?
                ORDER BY created_at DESC, kind, id DESC OFFSET ? ROWS FETCH NEXT 21 ROWS ONLY
                """, userId, page * 20L);
    }

    static BigDecimal discount(long points) {
        // Mỗi điểm dùng khi thanh toán giảm 1.000 đồng.
        return BigDecimal.valueOf(points).multiply(BigDecimal.valueOf(1000));
    }

    static long pointsToApply(long requested, BigDecimal remaining) {
        // Giới hạn số điểm để tiền giảm không vượt quá tiền hàng còn lại.
        return remaining.max(BigDecimal.ZERO).divideToIntegralValue(BigDecimal.valueOf(1000))
                .min(BigDecimal.valueOf(requested)).longValueExact();
    }

    static boolean valid(long requested, long available, BigDecimal remaining) {
        return requested >= 0 && requested <= available
                && discount(requested).compareTo(remaining) <= 0;
    }

    // Lock until checkout commits so concurrent sessions cannot spend the same points.
    // Kiểm tra số dư và tiền hàng trước khi cho khách dùng điểm.
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean canRedeem(long userId, long requested, BigDecimal remaining) {
        lockAccount(userId);
        return valid(requested, balance(userId), remaining);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockAccount(long userId) {
        var ids = jdbc.queryForList("""
                SELECT id FROM dbo.fitfood_users WITH (UPDLOCK, HOLDLOCK) WHERE id = ?
                """, Long.class, userId);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Tài khoản không tồn tại.");
        }
    }

    // Ghi giao dịch REDEEM với số điểm âm để trừ điểm đã dùng.
    @Transactional(propagation = Propagation.MANDATORY)
    public void redeem(long userId, long orderId, long points) {
        jdbc.update("""
                INSERT dbo.fitfood_points(user_id, order_id, kind, points)
                VALUES (?, ?, 'REDEEM', ?)
                """, userId, orderId, -points);
    }
}
