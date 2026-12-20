
package com.fitfood.controller;

import com.fitfood.payment.VnpayService;
import com.fitfood.order.OrderConfirmationEmailService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
public class VnpayController {
    private final com.fitfood.promotion.PromotionUsageService promotionUsage;
    private final OrderCancellationService cancellation;

    private final JdbcTemplate jdbc;
    private final VnpayService vnpayService;
    private final OrderConfirmationEmailService confirmationEmailService;

    @Value("${app.local-base-url:http://localhost:8081}")
    private String localBaseUrl;

    public VnpayController(JdbcTemplate jdbc, VnpayService vnpayService,
                           OrderConfirmationEmailService confirmationEmailService,
                           com.fitfood.promotion.PromotionUsageService promotionUsage,
                           OrderCancellationService cancellation) {
        this.promotionUsage = promotionUsage;
        this.cancellation = cancellation;
        this.jdbc = jdbc;
        this.vnpayService = vnpayService;
        this.confirmationEmailService = confirmationEmailService;
    }

    /**
     * VNPAY IPN - Server to server callback.
     */
    @Transactional
    @GetMapping(
            value = "/payment/vnpay/ipn",
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    @ResponseBody
    public Map<String, String> ipn(HttpServletRequest request) {

        // 1. Kiểm tra chữ ký VNPAY
        if (!vnpayService.isValidSignature(request.getParameterMap())) {
            return response("97", "Invalid signature");
        }

        String txnRef = request.getParameter("vnp_TxnRef");
        String responseCode = request.getParameter("vnp_ResponseCode");
        String transactionStatus = request.getParameter("vnp_TransactionStatus");
        String amountText = request.getParameter("vnp_Amount");

        // 2. Tìm thông tin thanh toán
        PaymentRecord payment = findPayment(txnRef);

        if (payment == null) {
            return response("01", "Order not found");
        }

        // 3. Kiểm tra số tiền
        if (!isAmountMatched(payment.amount(), amountText)) {
            return response("04", "Invalid amount");
        }

        Result result = settle(payment, responseCode, transactionStatus);
        if (result == Result.CONFLICT) return response("02", "Order already confirmed");
        if (result == Result.UNKNOWN) return response("99", "Invalid payment result");
        return response("00", "Confirm Success");
    }

    /**
     * Người dùng được chuyển về website sau khi thanh toán.
     */
    @Transactional
    @GetMapping("/payment/vnpay/return")
    public String paymentReturn(
            @RequestParam Map<String, String> params,
            HttpServletRequest request) {

        String baseUrl = localBaseUrl == null
                ? "http://localhost:8081"
                : localBaseUrl.trim();

        baseUrl = baseUrl.replaceAll("/+$", "");

        // 1. Kiểm tra chữ ký
        if (!vnpayService.isValidSignature(request.getParameterMap())) {
            return "redirect:" + baseUrl
                    + "/cart?paymentError=invalid";
        }

        // 2. Tìm đơn hàng
        String txnRef = params.getOrDefault("vnp_TxnRef", "");

        PaymentRecord payment = findPayment(txnRef);

        if (payment == null
                || !isAmountMatched(
                        payment.amount(),
                        params.get("vnp_Amount")
                )) {

            return "redirect:" + baseUrl
                    + "/cart?paymentError=invalid";
        }

        String responseCode = params.get("vnp_ResponseCode");
        String transactionStatus = params.get("vnp_TransactionStatus");

        Result result = settle(payment, responseCode, transactionStatus);
        if (result == Result.PAID) {

            return "redirect:" + baseUrl
                    + "/tai-khoan/don-hang/" + payment.orderId()
                    + "?paymentSuccess=1";
        }

        // Thanh toán thất bại: giữ nguyên giỏ hàng
        return "redirect:" + baseUrl
                + "/cart?recheckout=1&paymentError=1";
    }

    /**
     * Tìm thông tin thanh toán bằng mã giao dịch VNPAY.
     */
    private PaymentRecord findPayment(String txnRef) {

        if (txnRef == null || !txnRef.matches("[0-9]+_[0-9]+")) {
            return null;
        }

        var rows = jdbc.query(
                """
                SELECT p.id, p.order_id, p.amount, p.status, o.status AS order_status
                FROM dbo.fitfood_payments p WITH (UPDLOCK)
                JOIN dbo.fitfood_orders o WITH (UPDLOCK) ON o.id = p.order_id
                WHERE p.transaction_code = ?
                  AND p.payment_method = N'VNPAY'
                """,
                (rs, rowNum) -> new PaymentRecord(
                        rs.getLong("id"),
                        rs.getLong("order_id"),
                        rs.getBigDecimal("amount"),
                        rs.getString("status"),
                        rs.getString("order_status")
                ),
                txnRef
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Kiểm tra số tiền VNPAY gửi về.
     */
    private boolean isAmountMatched(
            BigDecimal expectedAmount,
            String amountText) {

        if (expectedAmount == null || amountText == null) {
            return false;
        }

        try {
            long receivedAmount = Long.parseLong(amountText);

            return expectedAmount
                    .movePointRight(2)
                    .longValueExact() == receivedAmount;

        } catch (NumberFormatException | ArithmeticException ex) {
            return false;
        }
    }

    private enum Result { PAID, FAILED, CONFLICT, UNKNOWN }

    // Both endpoints hold update locks on the payment and order until commit.
    private Result settle(PaymentRecord payment, String code, String status) {
        if ("Đã thanh toán".equals(payment.status())) return Result.PAID;
        boolean success = "00".equals(code) && "00".equals(status);
        if (!"Chờ xác nhận".equals(payment.orderStatus()) || !"Chưa thanh toán".equals(payment.status())) {
            return success ? Result.CONFLICT : Result.FAILED;
        }
        long orderId = payment.orderId();
        if (success) {
            jdbc.update("""
                UPDATE dbo.fitfood_payments SET status = N'Đã thanh toán', paid_at = SYSDATETIME()
                WHERE id = ?
                """, payment.id());
            promotionUsage.recordPaidOrder(orderId);
            clearPurchasedCartItems(orderId);
            confirmationEmailService.schedule(orderId);
            return Result.PAID;
        }

        // A missing or pending result is not a final rejection.
        if (!"02".equals(status) && !"24".equals(code)) return Result.UNKNOWN;
        int cancelled = jdbc.update("""
            UPDATE dbo.fitfood_orders SET status = N'Đã hủy'
            WHERE id = ? AND status = N'Chờ xác nhận'
              AND NOT EXISTS (SELECT 1 FROM dbo.fitfood_payments
                              WHERE order_id = ? AND status = N'Đã thanh toán')
            """, orderId, orderId);
        if (cancelled == 0) return Result.CONFLICT;
        jdbc.update("""
            UPDATE dbo.fitfood_payments SET status = N'Thanh toán thất bại'
            WHERE id = ?
            """, payment.id());
        cancellation.release(orderId);
        return Result.FAILED;
    }

    private void clearPurchasedCartItems(long orderId) {
        // Legacy orders lack a source row. Keep those carts intact.
        String rows = """
             FROM dbo.fitfood_cart_items ci
             JOIN dbo.fitfood_carts c ON c.id = ci.cart_id
             JOIN dbo.fitfood_orders o ON o.user_id = c.user_id
             JOIN dbo.fitfood_order_items oi ON oi.order_id = o.id
                 AND oi.source_cart_item_id = ci.id AND oi.product_id = ci.product_id
             WHERE o.id = ?
             """;
        jdbc.update("DELETE ci " + rows + " AND ci.quantity <= oi.quantity", orderId);
        jdbc.update("UPDATE ci SET quantity = ci.quantity - oi.quantity " + rows
                + " AND ci.quantity > oi.quantity", orderId);
    }

    /**
     * Trả kết quả cho VNPAY.
     */
    private Map<String, String> response(
            String code,
            String message) {

        return Map.of(
                "RspCode", code,
                "Message", message
        );
    }

    private record PaymentRecord(
            long id,
            long orderId,
            BigDecimal amount,
            String status,
            String orderStatus) {
    }
}
