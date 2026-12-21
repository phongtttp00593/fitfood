package com.fitfood.controller;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RewardAdminService {
    private final JdbcTemplate jdbc;
    private final LoyaltyService loyalty;
    public static final int PAGE_SIZE = 20;

    public RewardAdminService(JdbcTemplate jdbc, LoyaltyService loyalty) {
        this.jdbc = jdbc;
        this.loyalty = loyalty;
    }

    public record Member(
            long id,
            String name,
            String email,
            boolean enabled,
            long balance,
            long earned,
            long spent,
            long returned,
            long adjusted) {

        public RewardTier tier() {
            return RewardTier.of(earned);
        }
    }

    public record Search(String query, RewardTier tier, int page, String sort) {
        public Search {
            query = query == null ? "" : query.strip();
            if (query.length() > 120) {
                query = query.substring(0, 120);
            }
            page = Math.max(0, page);
            if (!List.of("balance", "earned", "name").contains(sort == null ? "" : sort)) {
                sort = "balance";
            }
        }

        String ordering() {
            return switch (sort) {
                case "name" -> "full_name ASC";
                case "earned" -> "earned DESC";
                default -> "balance DESC";
            };
        }

        long lower() {
            return tier == null ? 0 : tier.threshold;
        }

        long upper() {
            return tier == null || tier.next() == null ? Long.MAX_VALUE : tier.next().threshold;
        }
    }

    private static final String MEMBERS = """
            WITH amounts AS (
                SELECT user_id,
                       SUM(points) AS balance,
                       SUM(CASE WHEN kind = 'EARN' OR (kind = 'ADJUST' AND points > 0) THEN points ELSE 0 END) AS earned,
                       SUM(CASE WHEN kind IN ('REDEEM','VOUCHER') THEN -points ELSE 0 END) AS spent,
                       SUM(CASE WHEN kind IN ('REFUND','RETURN') THEN points ELSE 0 END) AS returned,
                       SUM(CASE WHEN kind = 'ADJUST' THEN points ELSE 0 END) AS adjusted
                  FROM dbo.fitfood_point_events
                 GROUP BY user_id
            ), members AS (
                SELECT u.id, u.full_name, u.email, u.enabled,
                       COALESCE(a.balance, 0) AS balance,
                       COALESCE(a.earned, 0) AS earned,
                       COALESCE(a.spent, 0) AS spent,
                       COALESCE(a.returned, 0) AS returned,
                       COALESCE(a.adjusted, 0) AS adjusted
                  FROM dbo.fitfood_users u
                  LEFT JOIN amounts a ON a.user_id = u.id
                 WHERE u.role = 'USER'
            )
            """;

    private static final org.springframework.jdbc.core.RowMapper<Member> MAPPER =
            (rs, row) -> new Member(
                    rs.getLong("id"),
                    rs.getString("full_name"),
                    rs.getString("email"),
                    rs.getBoolean("enabled"),
                    rs.getLong("balance"),
                    rs.getLong("earned"),
                    rs.getLong("spent"),
                    rs.getLong("returned"),
                    rs.getLong("adjusted"));

    // Tìm và sắp xếp danh sách thành viên theo bộ lọc.
    public List<Member> members(Search search) {
        return jdbc.query(MEMBERS + """
                SELECT * FROM members
                 WHERE earned >= ? AND earned < ?
                   AND (LEN(?) = 0
                     OR CHARINDEX(?, full_name) > 0
                     OR CHARINDEX(?, email) > 0
                     OR CONVERT(VARCHAR(20), id) = ?)
                ORDER BY %s, id
                OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """.formatted(search.ordering()), MAPPER,
                search.lower(), search.upper(),
                search.query(), search.query(), search.query(), search.query(),
                (long) search.page() * PAGE_SIZE, PAGE_SIZE + 1);
    }

    // Lấy thông tin điểm của một thành viên.
    public Member member(long id) {
        return jdbc.query(MEMBERS + "SELECT * FROM members WHERE id = ?", MAPPER, id)
                .stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy khách hàng."));
    }

    // Tổng hợp số liệu cho trang quản lý điểm.
    public Map<String, Object> totals() {
        return jdbc.queryForMap(MEMBERS + """
                SELECT COUNT_BIG(*) AS members_count,
                       COALESCE(SUM(balance),0) AS total_balance,
                       COALESCE(SUM(earned),0) AS total_earned,
                       COALESCE(SUM(spent),0) AS total_spent
                FROM members
                """);
    }

    // Tra cứu lịch sử điều chỉnh điểm theo thành viên và trang.
    public List<Map<String, Object>> audit(long id, int page) {
        return jdbc.queryForList("""
                SELECT a.points, a.reason, u.full_name AS operator_name,
                       a.admin_id, a.id,
                       FORMAT(a.created_at, 'dd/MM/yyyy HH:mm') AS event_time
                  FROM dbo.fitfood_point_adjustments a
                  JOIN dbo.fitfood_users u ON u.id = a.admin_id
                 WHERE a.user_id = ?
                 ORDER BY a.id DESC
                 OFFSET ? ROWS FETCH NEXT 21 ROWS ONLY
                """, id, (long) page * PAGE_SIZE);
    }

    public record Adjustment(long amount, String reason, UUID requestId, long expected) {
        public Adjustment {
            if (amount == 0 || amount < -10000 || amount > 10000) {
                throw new IllegalArgumentException("Mỗi lần chỉ được cộng hoặc trừ từ 1 đến 10.000 điểm.");
            }
            reason = reason == null ? "" : reason.strip();
            if (reason.length() < 5 || reason.length() > 250) {
                throw new IllegalArgumentException("Vui lòng ghi lý do từ 5 đến 250 ký tự.");
            }
            if (requestId == null) {
                throw new IllegalArgumentException("Hãy tải lại trang trước khi điều chỉnh.");
            }
        }

        void validateBalance(long current) {
            if (expected != current) {
                throw new IllegalArgumentException("Số dư vừa thay đổi. Kiểm tra số dư mới trước khi thực hiện.");
            }
            if (amount < -current) {
                throw new IllegalArgumentException("Không thể trừ quá số dư hiện có.");
            }
        }
    }

    // Kiểm tra yêu cầu cộng hoặc trừ điểm của admin trước khi ghi nhật ký.
    @Transactional
    public boolean adjust(String operator, long memberId, Adjustment change) {
        var admins = jdbc.queryForList("""
                SELECT id FROM dbo.fitfood_users
                 WHERE email = ? AND role = 'ADMIN' AND enabled = 1
                """, Long.class, operator);
        if (admins.size() != 1 || admins.get(0) == memberId) {
            throw new IllegalArgumentException("Tài khoản không có quyền điều chỉnh.");
        }
        loyalty.lockAccount(memberId);
        Member customer = member(memberId);
        if (!customer.enabled()) {
            throw new IllegalArgumentException("Tài khoản khách hàng đã bị khóa.");
        }

        Integer existing = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_point_adjustments
                 WHERE request_id = CONVERT(uniqueidentifier, ?)
                """, Integer.class, change.requestId().toString());
        if (existing != 0) {
            return false;
        }
        change.validateBalance(customer.balance());
        jdbc.update("""
                INSERT dbo.fitfood_point_adjustments
                       (user_id, admin_id, points, reason, request_id)
                VALUES (?, ?, ?, ?, CONVERT(uniqueidentifier, ?))
                """, memberId, admins.get(0), change.amount(),
                change.reason(), change.requestId().toString());
        return true;
    }
}
