package com.fitfood.order;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class OrderConfirmationEmailService {
    private static final Logger log = LoggerFactory.getLogger(OrderConfirmationEmailService.class);
    private final JdbcTemplate jdbc;
    private final JavaMailSender mailSender;
    private final String mailUser;

    public OrderConfirmationEmailService(JdbcTemplate jdbc, JavaMailSender mailSender,
            @Value("${spring.mail.username:}") String mailUser) {
        this.jdbc = jdbc;
        this.mailSender = mailSender;
        this.mailUser = mailUser;
    }

    public void schedule(long orderId) {
        try {
            var orders = jdbc.query("""
                    SELECT u.email, u.full_name, o.subtotal, o.discount, o.delivery_fee, o.total,
                           d.receiver_name, d.receiver_phone, d.delivery_address, p.payment_method
                    FROM dbo.fitfood_orders o
                    JOIN dbo.fitfood_users u ON u.id = o.user_id
                    JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
                    JOIN dbo.fitfood_payments p ON p.order_id = o.id
                    WHERE o.id = ?
                    """, (rs, row) -> new OrderDetails(rs.getString("email"), rs.getString("full_name"),
                    rs.getBigDecimal("subtotal"), rs.getBigDecimal("discount"), rs.getBigDecimal("delivery_fee"),
                    rs.getBigDecimal("total"), rs.getString("receiver_name"), rs.getString("receiver_phone"),
                    rs.getString("delivery_address"), rs.getString("payment_method")), orderId);
            if (orders.isEmpty()) {
                log.error("Không tìm thấy thông tin gửi email cho đơn hàng #{}", orderId);
                return;
            }
            OrderDetails order = orders.get(0);
            var items = jdbc.query("""
                    SELECT CONCAT(product_name, N' · ' + combo_variant) product_name, quantity, unit_price, line_total
                    FROM dbo.fitfood_order_items WHERE order_id = ? ORDER BY id
                    """, (rs, row) -> "- " + rs.getString("product_name") + " × " + rs.getInt("quantity")
                    + " (" + money(rs.getBigDecimal("unit_price")) + ") = " + money(rs.getBigDecimal("line_total")), orderId);
            String body = "Xin chào " + order.customerName() + ",\n\n"
                    + "Cảm ơn bạn đã đặt hàng tại FITFOOD. Đơn hàng #" + orderId + " đã được đặt thành công.\n\n"
                    + "Chi tiết đơn hàng:\n" + String.join("\n", items) + "\n\n"
                    + "Tạm tính: " + money(order.subtotal()) + "\n"
                    + "Giảm giá: " + money(order.discount()) + "\n"
                    + "Phí giao hàng: " + money(order.deliveryFee()) + "\n"
                    + "Tổng cộng: " + money(order.total()) + "\n"
                    + "Phương thức thanh toán: " + order.paymentMethod() + "\n\n"
                    + "Người nhận: " + order.receiverName() + "\n"
                    + "Số điện thoại: " + order.receiverPhone() + "\n"
                    + "Địa chỉ giao hàng: " + order.address() + "\n\n"
                    + "Cảm ơn bạn đã lựa chọn FITFOOD!";
            SimpleMailMessage message = new SimpleMailMessage();
            message.setTo(order.email());
            if (mailUser != null && !mailUser.isBlank()) message.setFrom(mailUser);
            message.setSubject("FITFOOD - Xác nhận đơn hàng #" + orderId);
            message.setText(body);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        mailSender.send(message);
                    } catch (Exception ex) {
                        log.error("Không gửi được email xác nhận đơn hàng #{}", orderId, ex);
                    }
                }
            });
        } catch (Exception ex) {
            log.error("Không chuẩn bị được email xác nhận đơn hàng #{}", orderId, ex);
        }
    }

    private static String money(BigDecimal amount) {
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN"))
                .format(amount == null ? BigDecimal.ZERO : amount) + " đ";
    }

    private record OrderDetails(String email, String customerName, BigDecimal subtotal, BigDecimal discount,
            BigDecimal deliveryFee, BigDecimal total, String receiverName, String receiverPhone,
            String address, String paymentMethod) { }
}
