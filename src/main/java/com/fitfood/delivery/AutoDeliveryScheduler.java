package com.fitfood.delivery;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mô phỏng giao hàng tự động khi chạy local:
 * Đơn chuyển sang "Đang giao" sau 20 giây sẽ tự động hoàn tất ("Đã giao" / "Hoàn thành")
 * và tự đánh dấu "Đã thanh toán" đối với đơn COD.
 */
@Component
public class AutoDeliveryScheduler {

    private static final int AUTO_COMPLETE_SECONDS = 20;
    private final JdbcTemplate jdbc;

    public AutoDeliveryScheduler(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // Tắt tự động chốt "Đã giao" sau 20s để Admin/GHN chủ động xác nhận giao hàng
    @Transactional
    public void completeInTransitDeliveries() {
        List<Long> orderIds = jdbc.query("""
            SELECT o.id
            FROM dbo.fitfood_orders o
            JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
            WHERE o.status = N'Đang giao'
              AND d.status = N'Đang giao'
              AND d.sent_at IS NOT NULL
              AND DATEDIFF(SECOND, d.sent_at, SYSDATETIME()) >= ?
            """, (rs, rowNum) -> rs.getLong("id"), AUTO_COMPLETE_SECONDS);

        for (Long orderId : orderIds) {
            jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET status = N'Đã giao',
                    delivered_at = COALESCE(delivered_at, SYSDATETIME())
                WHERE order_id = ?
                  AND status = N'Đang giao'
                """, orderId);

            jdbc.update("""
                UPDATE dbo.fitfood_orders
                SET status = N'Hoàn thành'
                WHERE id = ?
                  AND status = N'Đang giao'
                """, orderId);

            jdbc.update("""
                UPDATE dbo.fitfood_payments
                SET status = N'Đã thanh toán',
                    paid_at = COALESCE(paid_at, SYSDATETIME())
                WHERE order_id = ?
                  AND payment_method IN (N'COD', N'Thanh toán khi nhận hàng (COD)')
                  AND status = N'Chưa thanh toán'
                """, orderId);
        }
    }
}
