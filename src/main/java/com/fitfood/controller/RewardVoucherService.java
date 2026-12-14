package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fitfood.controller.RewardVoucher.Ticket;

@Service
public class RewardVoucherService {
    private final JdbcTemplate jdbc;
    private final LoyaltyService loyalty;

    private static final String SELECT_TICKETS = """
            SELECT id, title, cost, amount, minimum_amount, order_id, returned_at,
                   FORMAT(issued_at,'dd/MM/yyyy HH:mm') AS issued
              FROM dbo.fitfood_reward_vouchers
             WHERE user_id = ?
            """;

    private static final RowMapper<Ticket> TICKET = (rs, index) -> new Ticket(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getLong("cost"),
            rs.getLong("amount"),
            rs.getLong("minimum_amount"),
            rs.getString("issued"),
            rs.getObject("order_id", Long.class),
            rs.getTimestamp("returned_at") != null);

    public RewardVoucherService(JdbcTemplate jdbc, LoyaltyService loyalty) {
        this.jdbc = jdbc;
        this.loyalty = loyalty;
    }

    public List<Ticket> available(long userId) {
        return jdbc.query(SELECT_TICKETS + """
                   AND returned_at IS NULL
                   AND order_id IS NULL
                 ORDER BY minimum_amount, id
                """, TICKET, userId);
    }

    public List<Ticket> archived(long userId, int page) {
        return jdbc.query(SELECT_TICKETS + """
                   AND (returned_at IS NOT NULL OR order_id IS NOT NULL)
                 ORDER BY id DESC
                 OFFSET ? ROWS FETCH NEXT 11 ROWS ONLY
                """, TICKET, userId, Math.max(0, page) * 10L);
    }

    @Transactional
    public boolean exchange(long userId, RewardVoucher offer, UUID requestId) {
        loyalty.lockAccount(userId);
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_reward_vouchers
                 WHERE user_id = ? AND request_id = CONVERT(uniqueidentifier, ?)
                """, Integer.class, userId, requestId.toString());
        if (count > 0) {
            return false;
        }
        offer.check(loyalty.progress(userId).current(), loyalty.balance(userId));

        jdbc.update("""
                INSERT dbo.fitfood_reward_vouchers
                    (user_id, request_id, title, cost, amount, minimum_amount)
                VALUES (?, CONVERT(uniqueidentifier, ?), ?, ?, ?, ?)
                """, userId, requestId.toString(), offer.title,
                offer.cost, offer.amount, offer.minimum);
        return true;
    }

    @Transactional
    public boolean giveBack(long userId, long ticketId) {
        loyalty.lockAccount(userId);
        int updated = jdbc.update("""
                UPDATE dbo.fitfood_reward_vouchers
                   SET returned_at = SYSDATETIME()
                 WHERE user_id = ? AND id = ?
                   AND returned_at IS NULL
                   AND order_id IS NULL
                """, userId, ticketId);
        return updated == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = IllegalArgumentException.class)
    public BigDecimal quote(long userId, long ticketId, BigDecimal remaining) {
        loyalty.lockAccount(userId);
        Ticket ticket = jdbc.query(SELECT_TICKETS + " AND id = ?", TICKET, userId, ticketId)
                .stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Voucher không khả dụng."));
        return ticket.discount(remaining);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(long userId, long ticketId, long orderId) {
        int updated = jdbc.update("""
                UPDATE dbo.fitfood_reward_vouchers
                   SET order_id = ?
                 WHERE user_id = ? AND id = ?
                   AND returned_at IS NULL AND order_id IS NULL
                """, orderId, userId, ticketId);
        if (updated != 1) {
            throw new IllegalStateException("Voucher đã được dùng. Không thể tạo đơn hàng.");
        }
    }
}
