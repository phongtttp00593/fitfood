package com.fitfood.controller;

import jakarta.annotation.PostConstruct;
import com.fitfood.support.SupportChatEvents;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/order-notifications")
@PreAuthorize("hasAnyRole('ADMIN', 'EMPLOYEE')")
public class EmployeeOrderNotificationController {

    private final JdbcTemplate jdbc;
    private final SupportChatEvents supportEvents;

    public EmployeeOrderNotificationController(JdbcTemplate jdbc, SupportChatEvents supportEvents) {
        this.jdbc = jdbc;
        this.supportEvents = supportEvents;
    }

    @PostConstruct
    void ensureNotificationColumns() {
        jdbc.execute("""
            IF COL_LENGTH(N'dbo.fitfood_orders', N'staff_assigned_at') IS NULL
                ALTER TABLE dbo.fitfood_orders ADD staff_assigned_at DATETIME2(7) NULL;

            IF COL_LENGTH(N'dbo.fitfood_orders', N'staff_assignment_read_at') IS NULL
                ALTER TABLE dbo.fitfood_orders ADD staff_assignment_read_at DATETIME2(7) NULL;

            IF COL_LENGTH(N'dbo.fitfood_orders', N'admin_notification_read_at') IS NULL
                ALTER TABLE dbo.fitfood_orders ADD admin_notification_read_at DATETIME2(7) NULL;
            """);
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    @GetMapping
    public ResponseEntity<NotificationFeed> list(Authentication authentication) {
        List<Notification> notifications;
        if (isAdmin(authentication)) {
            notifications = jdbc.query("""
                SELECT TOP (20) o.id,
                       CONVERT(varchar(33), o.placed_at, 126) AS assigned_at,
                       o.admin_notification_read_at AS read_at,
                       COUNT(CASE WHEN o.admin_notification_read_at IS NULL
                                   AND o.status = N'Chờ xác nhận' THEN 1 END) OVER () AS unread_count
                FROM dbo.fitfood_orders o
                WHERE (o.status = N'Chờ xác nhận' OR o.admin_notification_read_at IS NOT NULL)
                  AND NOT EXISTS (
                      SELECT 1
                      FROM dbo.fitfood_payments p_unpaid
                      WHERE p_unpaid.order_id = o.id
                        AND p_unpaid.payment_method = N'VNPAY'
                        AND p_unpaid.status <> N'Đã thanh toán'
                        AND NOT EXISTS (
                            SELECT 1 FROM dbo.fitfood_payments p_paid
                            WHERE p_paid.order_id = o.id AND p_paid.status = N'Đã thanh toán'
                        )
                  )
                ORDER BY CASE WHEN o.admin_notification_read_at IS NULL THEN 0 ELSE 1 END,
                         o.placed_at DESC, o.id DESC
                """, (rs, row) -> new Notification(
                    rs.getString("id"), rs.getString("assigned_at"),
                    rs.getTimestamp("read_at") != null, rs.getInt("unread_count")));
        } else {
            notifications = jdbc.query("""
                SELECT TOP (20) o.id, CONVERT(varchar(33), o.staff_assigned_at, 126) AS assigned_at,
                       o.staff_assignment_read_at AS read_at,
                       COUNT(CASE WHEN o.staff_assignment_read_at IS NULL THEN 1 END) OVER () AS unread_count
                FROM dbo.fitfood_orders o
                JOIN dbo.fitfood_users staff ON staff.id = o.assigned_staff_id
                WHERE staff.email = ? AND staff.role = N'EMPLOYEE' AND staff.enabled = 1
                  AND o.staff_assigned_at IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1
                      FROM dbo.fitfood_payments p_unpaid
                      WHERE p_unpaid.order_id = o.id
                        AND p_unpaid.payment_method = N'VNPAY'
                        AND p_unpaid.status <> N'Đã thanh toán'
                        AND NOT EXISTS (
                            SELECT 1 FROM dbo.fitfood_payments p_paid
                            WHERE p_paid.order_id = o.id AND p_paid.status = N'Đã thanh toán'
                        )
                  )
                ORDER BY CASE WHEN o.staff_assignment_read_at IS NULL THEN 0 ELSE 1 END,
                         o.staff_assigned_at DESC, o.id DESC
                """, (rs, row) -> new Notification(
                    rs.getString("id"), rs.getString("assigned_at"),
                    rs.getTimestamp("read_at") != null, rs.getInt("unread_count")),
                    authentication.getName());
        }

        int unreadCount = notifications.isEmpty() ? 0 : notifications.get(0).unreadCount();
        Integer supportObj = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT m.ticket_id)
                FROM dbo.fitfood_support_messages m
                WHERE m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                  AND m.seen_at IS NULL
                  AND ISNULL(m.is_recalled, 0) = 0
                """, Integer.class);
        int unreadSupportCount = supportObj == null ? 0 : supportObj;
        List<SupportNotification> supportMessages = jdbc.query("""
                SELECT TOP (15)
                       t.id AS ticket_id,
                       (SELECT MAX(m.id) FROM dbo.fitfood_support_messages m
                        WHERE m.ticket_id = t.id AND m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                          AND ISNULL(m.is_recalled, 0) = 0) AS last_message_id,
                       COALESCE(NULLIF(LTRIM(RTRIM(u.full_name)), N''), u.email, N'Khách hàng') AS customer_name,
                       (
                           SELECT TOP 1 m.content
                           FROM dbo.fitfood_support_messages m
                           WHERE m.ticket_id = t.id
                             AND m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                             AND ISNULL(m.is_recalled, 0) = 0
                           ORDER BY m.created_at DESC, m.id DESC
                       ) AS last_message,
                       CONVERT(varchar(33), (
                           SELECT MAX(m.created_at)
                           FROM dbo.fitfood_support_messages m
                           WHERE m.ticket_id = t.id
                             AND m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                             AND ISNULL(m.is_recalled, 0) = 0
                       ), 126) AS last_at,
                       CASE WHEN EXISTS (
                           SELECT 1
                           FROM dbo.fitfood_support_messages m
                           WHERE m.ticket_id = t.id
                             AND m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                             AND m.seen_at IS NULL
                             AND ISNULL(m.is_recalled, 0) = 0
                       ) THEN 0 ELSE 1 END AS is_read
                FROM dbo.fitfood_support_tickets t
                LEFT JOIN dbo.fitfood_users u ON u.id = t.user_id
                WHERE EXISTS (
                    SELECT 1
                    FROM dbo.fitfood_support_messages m
                    WHERE m.ticket_id = t.id
                      AND m.sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                      AND ISNULL(m.is_recalled, 0) = 0
                )
                ORDER BY is_read ASC, last_at DESC, t.id DESC
                """, (rs, row) -> new SupportNotification(
                    rs.getLong("ticket_id"),
                    rs.getString("customer_name"),
                    rs.getString("last_message"),
                    rs.getString("last_at"),
                    rs.getInt("is_read") == 1,
                    rs.getLong("last_message_id")));

        List<Assignment> assignments = notifications.stream()
                .map(row -> new Assignment(row.orderId(), row.assignedAt(), row.read()))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new NotificationFeed(unreadCount, unreadSupportCount, assignments, supportMessages));
    }

    @PostMapping("/support/{ticketId}/read")
    public ResponseEntity<Void> markSupportAsRead(@PathVariable long ticketId) {
        int updated = jdbc.update("""
                UPDATE dbo.fitfood_support_messages
                SET seen_at = SYSUTCDATETIME()
                WHERE ticket_id = ?
                  AND sender_role NOT IN (N'ADMIN', N'EMPLOYEE')
                  AND seen_at IS NULL
                  AND ISNULL(is_recalled, 0) = 0
                """, ticketId);
        if (updated > 0) supportEvents.ticketChanged(ticketId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{orderId}/read")
    public ResponseEntity<Void> markAsRead(@PathVariable long orderId, @RequestParam String assignedAt,
            Authentication authentication) {
        if (isAdmin(authentication)) {
            jdbc.update("""
                UPDATE dbo.fitfood_orders
                SET admin_notification_read_at = SYSUTCDATETIME()
                WHERE id = ? AND admin_notification_read_at IS NULL
                """, orderId);
        } else {
            jdbc.update("""
                UPDATE o SET staff_assignment_read_at = SYSUTCDATETIME()
                FROM dbo.fitfood_orders o
                JOIN dbo.fitfood_users staff ON staff.id = o.assigned_staff_id
                WHERE o.id = ? AND staff.email = ? AND staff.role = N'EMPLOYEE' AND staff.enabled = 1
                  AND o.staff_assigned_at = TRY_CONVERT(datetime2(7), ?, 126)
                  AND o.staff_assignment_read_at IS NULL
                """, orderId, authentication.getName(), assignedAt);
        }
        return ResponseEntity.noContent().build();
    }

    private record Notification(String orderId, String assignedAt, boolean read, int unreadCount) {}

    public record Assignment(String orderId, String assignedAt, boolean read) {}

    public record SupportNotification(long ticketId, String customerName, String preview, String sentAt, boolean read,
                                      long lastMessageId) {}

    public record NotificationFeed(int unreadCount, int unreadSupportCount, List<Assignment> assignments,
                                   List<SupportNotification> supportMessages) {}
}
