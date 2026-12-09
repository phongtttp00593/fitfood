package com.fitfood.support;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class SupportMessageReceipts {
    private final JdbcTemplate jdbc;

    public SupportMessageReceipts(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @PostConstruct
    void ensureColumns() {
        jdbc.execute("""
            IF COL_LENGTH(N'dbo.fitfood_support_messages', N'delivered_at') IS NULL
                ALTER TABLE dbo.fitfood_support_messages ADD delivered_at DATETIME2 NULL;
            IF COL_LENGTH(N'dbo.fitfood_support_messages', N'seen_at') IS NULL
                ALTER TABLE dbo.fitfood_support_messages ADD seen_at DATETIME2 NULL;
            UPDATE dbo.fitfood_support_tickets
            SET status = N'Đã xử lý'
            WHERE title = N'Chat hỗ trợ FITFOOD' AND status = N'Đã đóng';
            """);
    }

    public int customerReceived(long userId, long throughId, boolean seen) {
        return update("t.user_id = ? AND m.sender_role = 'ADMIN'", userId, throughId, seen);
    }

    public int staffReceived(long ticketId, long throughId, boolean seen) {
        return update("t.id = ? AND m.sender_role = 'USER'", ticketId, throughId, seen);
    }

    private int update(String filter, long owner, long throughId, boolean seen) {
        if (throughId <= 0) return 0;
        String statement = seen ? """
            UPDATE m SET delivered_at = COALESCE(m.delivered_at, SYSDATETIME()), seen_at = SYSDATETIME()
            FROM dbo.fitfood_support_messages m JOIN dbo.fitfood_support_tickets t ON t.id = m.ticket_id
            WHERE %s AND m.id <= ? AND m.seen_at IS NULL
            """ : """
            UPDATE m SET delivered_at = SYSDATETIME()
            FROM dbo.fitfood_support_messages m JOIN dbo.fitfood_support_tickets t ON t.id = m.ticket_id
            WHERE %s AND m.id <= ? AND m.delivered_at IS NULL
            """;
        return jdbc.update(statement.formatted(filter), owner, throughId);
    }
}
