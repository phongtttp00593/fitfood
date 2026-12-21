
package com.fitfood.support;

import java.sql.Timestamp;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdminSupportChatService {

    private static final String CHAT_TITLE =
            "Chat hỗ trợ FITFOOD";

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    private final JdbcTemplate jdbc;

    public AdminSupportChatService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Conversation(
            long id,
            String customerName,
            String customerEmail,
            String status,
            String preview,
            String lastAt,
            int unreadCount
    ) {}

    public record ChatMessage(
            long id,
            String sender,
            String content,
            String sentAt,
            Long sentAtMillis,
            boolean edited,
            boolean recalled,
            boolean canManage,
            long senderId,
            String deliveryStatus
    ) {}

    public record ConversationDetail(
            Conversation conversation,
            List<ChatMessage> messages
    ) {}

    private static final int PAGE_SIZE = 10;

    public record ConversationPage(List<Conversation> items, int page, int total, int pageSize) {}

    @Transactional(readOnly = true)
    public ConversationPage conversations(int requestedPage, String keyword, String status) {
        String source = """
                FROM dbo.fitfood_support_tickets AS t
                JOIN dbo.fitfood_users AS u ON u.id = t.user_id
                OUTER APPLY (
                    SELECT TOP (1) m.content, m.created_at
                    FROM dbo.fitfood_support_messages AS m
                    WHERE m.ticket_id = t.id
                    ORDER BY m.id DESC
                ) AS last_message
                """;
        String filter = " WHERE t.title = ?";
        List<Object> args = new ArrayList<>();
        args.add(CHAT_TITLE);
        if ("Chờ xử lý".equals(status)) {
            filter += " AND t.status IN (N'Chờ xử lý', N'Chưa xử lý')";
        } else if (!status.isBlank()) {
            filter += " AND t.status = ?";
            args.add(status);
        }
        if (!keyword.isEmpty()) {
            filter += """
                     AND CHARINDEX(LOWER(?), LOWER(CONCAT(t.id, N' ', u.full_name, N' ',
                         u.email, N' ', COALESCE(last_message.content, t.content)))) > 0
                    """;
            args.add(keyword);
        }
        int total = jdbc.queryForObject("SELECT COUNT(*) " + source + filter, Integer.class, args.toArray());
        int page = Math.max(1, Math.min(requestedPage, (total - 1) / PAGE_SIZE + 1));
        if (total == 0) return new ConversationPage(List.of(), page, total, PAGE_SIZE);

        args.add((page - 1) * PAGE_SIZE);
        args.add(PAGE_SIZE);
        List<Conversation> items = jdbc.query(
                """
                SELECT
                    t.id,
                    u.full_name AS customer_name,
                    u.email AS customer_email,
                    t.status,
                    COALESCE(last_message.content, t.content)
                        AS preview,
                    COALESCE(
                        last_message.created_at,
                        t.created_at
                    ) AS last_activity,
                    unread.unread_count
                """ + source + """
                OUTER APPLY (
                    SELECT COUNT(*) AS unread_count
                    FROM dbo.fitfood_support_messages AS m
                    WHERE m.ticket_id = t.id AND m.sender_role = 'USER'
                      AND m.seen_at IS NULL AND ISNULL(m.is_recalled, 0) = 0
                ) AS unread
                """ + filter + """

                ORDER BY
                    CASE
                        WHEN t.status IN (N'Chờ xử lý', N'Chưa xử lý') THEN 0
                        WHEN t.status = N'Đang xử lý' THEN 1
                        WHEN t.status = N'Đã xử lý' THEN 3
                        ELSE 2
                    END,
                    CASE WHEN unread.unread_count > 0 THEN 0 ELSE 1 END,
                    t.created_at ASC,
                    t.id ASC
                OFFSET ? ROWS FETCH NEXT ? ROWS ONLY
                """,
                (rs, rowNum) -> new Conversation(
                        rs.getLong("id"),
                        rs.getString("customer_name"),
                        rs.getString("customer_email"),
                        rs.getString("status"),
                        rs.getString("preview"),
                        format(rs.getTimestamp("last_activity")),
                        rs.getInt("unread_count")
                ),
                args.toArray()
        );
        return new ConversationPage(items, page, total, PAGE_SIZE);
    }

    @Transactional(readOnly = true)
    public boolean messageBelongsToTicket(
            long ticketId,
            long messageId) {

        Integer count = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM dbo.fitfood_support_messages AS m
                JOIN dbo.fitfood_support_tickets AS t
                    ON t.id = m.ticket_id
                WHERE m.id = ?
                  AND m.ticket_id = ?
                  AND t.title = ?
                """,
                Integer.class,
                messageId,
                ticketId,
                CHAT_TITLE
        );

        return count != null && count > 0;
    }

    @Transactional(readOnly = true)
    public ConversationDetail conversation(long ticketId) {
        return loadConversation(ticketId);
    }

    @Transactional
    public ConversationDetail reply(
            long ticketId,
            long adminId,
            String rawMessage) {

        String message = rawMessage == null
                ? ""
                : rawMessage.strip();

        if (message.isEmpty() || message.length() > 1000) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Tin nhắn phải có từ 1 đến 1000 ký tự."
            );
        }

        List<Long> ids = jdbc.query(
                """
                SELECT id
                FROM dbo.fitfood_support_tickets
                WITH (UPDLOCK, HOLDLOCK)
                WHERE id = ?
                  AND title = ?
                  AND resolved_at IS NULL
                  AND status <> N'Đã xử lý'
                """,
                (rs, rowNum) -> rs.getLong("id"),
                ticketId,
                CHAT_TITLE
        );

        if (ids.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Không tìm thấy cuộc trò chuyện đang mở."
            );
        }

        jdbc.update(
                """
                INSERT INTO dbo.fitfood_support_messages
                    (
                        ticket_id,
                        sender_user_id,
                        sender_role,
                        content
                    )
                VALUES (?, ?, 'ADMIN', ?)
                """,
                ticketId,
                adminId,
                message
        );

        jdbc.update(
                """
                UPDATE dbo.fitfood_support_tickets
                SET status = N'Đang xử lý',
                    resolved_at = NULL
                WHERE id = ?
                  AND title = ?
                """,
                ticketId,
                CHAT_TITLE
        );

        return loadConversation(ticketId);
    }

    @Transactional
    public ConversationDetail close(long ticketId) {

        int updated = jdbc.update(
                """
                UPDATE dbo.fitfood_support_tickets
                SET status = N'Đã xử lý',
                    resolved_at = COALESCE(resolved_at, SYSDATETIME())
                WHERE id = ?
                  AND title = ?
                """,
                ticketId,
                CHAT_TITLE
        );

        if (updated == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Không tìm thấy cuộc trò chuyện."
            );
        }

        return loadConversation(ticketId);
    }

    private ConversationDetail loadConversation(long ticketId) {

        List<Conversation> found = jdbc.query(
                """
                SELECT
                    t.id,
                    u.full_name AS customer_name,
                    u.email AS customer_email,
                    t.status,
                    t.content AS preview,
                    t.created_at AS last_activity,
                    (SELECT COUNT(*) FROM dbo.fitfood_support_messages AS unread
                     WHERE unread.ticket_id = t.id AND unread.sender_role = 'USER'
                       AND unread.seen_at IS NULL AND ISNULL(unread.is_recalled, 0) = 0) AS unread_count
                FROM dbo.fitfood_support_tickets AS t
                JOIN dbo.fitfood_users AS u
                    ON u.id = t.user_id
                WHERE t.id = ?
                  AND t.title = ?
                """,
                (rs, rowNum) -> new Conversation(
                        rs.getLong("id"),
                        rs.getString("customer_name"),
                        rs.getString("customer_email"),
                        rs.getString("status"),
                        rs.getString("preview"),
                        format(rs.getTimestamp("last_activity")),
                        rs.getInt("unread_count")
                ),
                ticketId,
                CHAT_TITLE
        );

        if (found.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Không tìm thấy cuộc trò chuyện."
            );
        }

        List<ChatMessage> messages = new ArrayList<>(
                jdbc.query(
                    """
                    SELECT TOP (200)
                        id,
                        sender_role,
                        sender_user_id,
                        content,
                        created_at,
                        edited_at,
                        is_recalled,
                        delivered_at,
                        seen_at
                    FROM dbo.fitfood_support_messages
                    WHERE ticket_id = ?
                    ORDER BY id DESC
                    """,
                    (rs, rowNum) -> {

                        boolean recalled =
                                rs.getBoolean("is_recalled");

                        String sender =
                                rs.getString("sender_role");

                        boolean edited =
                                rs.getTimestamp("edited_at") != null
                                && !recalled;

                        return new ChatMessage(
                                rs.getLong("id"),
                                sender,
                                rs.getString("content"),
                                format(rs.getTimestamp("created_at")),
                                rs.getTimestamp("created_at") == null ? null : rs.getTimestamp("created_at").getTime(),
                                edited,
                                recalled,
                                !recalled && "ADMIN".equals(sender),
                                rs.getLong("sender_user_id"),
                                rs.getTimestamp("seen_at") != null ? "SEEN" : rs.getTimestamp("delivered_at") != null ? "DELIVERED" : "SENT"
                        );
                    },
                    ticketId
                )
        );

        Collections.reverse(messages);

        return new ConversationDetail(
                found.get(0),
                messages
        );
    }

    private String format(Timestamp value) {
        return value == null
                ? ""
                : value.toLocalDateTime().format(TIME_FORMAT);
    }
}
