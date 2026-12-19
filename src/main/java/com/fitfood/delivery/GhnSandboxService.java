package com.fitfood.delivery;

import com.fitfood.shipping.ShippingService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class GhnSandboxService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcTemplate jdbc;
    private final ShippingService shippingService;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Value("${ahamove.api-url:https://partner-apistg.ahamove.com/v3}")
    private String apiUrl;

    @Value("${ahamove.api-key:}")
    private String apiKey;

    @Value("${ahamove.mobile:}")
    private String mobile;

    @Value("${ahamove.service-id:HPH-BIKE}")
    private String serviceId;

    @Value("${ahamove.from-name:FITFOOD Hai Phong}")
    private String fromName;

    @Value("${ahamove.from-address:TD2.23 KDT Golden Point, Dong Hoa, Hai Phong}")
    private String fromAddress;

    @Value("${shipping.store-latitude:20.8449}")
    private double storeLat;

    @Value("${shipping.store-longitude:106.6881}")
    private double storeLng;

    private volatile String cachedToken;
    private volatile Instant tokenFetchedAt = Instant.EPOCH;

    public GhnSandboxService(JdbcTemplate jdbc, ShippingService shippingService) {
        this.jdbc = jdbc;
        this.shippingService = shippingService;
    }

    @PostConstruct
    void ensureGhnColumns() {
        jdbc.execute("""
            IF COL_LENGTH(N'dbo.fitfood_deliveries', N'ghn_order_code') IS NULL
                ALTER TABLE dbo.fitfood_deliveries ADD ghn_order_code VARCHAR(50) NULL;
            IF COL_LENGTH(N'dbo.fitfood_deliveries', N'ghn_status') IS NULL
                ALTER TABLE dbo.fitfood_deliveries ADD ghn_status VARCHAR(80) NULL;
            IF COL_LENGTH(N'dbo.fitfood_deliveries', N'ghn_expected_delivery') IS NULL
                ALTER TABLE dbo.fitfood_deliveries ADD ghn_expected_delivery DATETIME2(7) NULL;
            IF COL_LENGTH(N'dbo.fitfood_deliveries', N'ghn_fee') IS NULL
                ALTER TABLE dbo.fitfood_deliveries ADD ghn_fee DECIMAL(18,2) NULL;
            IF COL_LENGTH(N'dbo.fitfood_deliveries', N'ghn_synced_at') IS NULL
                ALTER TABLE dbo.fitfood_deliveries ADD ghn_synced_at DATETIME2(7) NULL;
            """);
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank() && mobile != null && !mobile.isBlank();
    }

    public String getShopId() {
        return mobile == null ? "" : mobile.trim();
    }

    public String createSandboxOrder(long deliveryId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình AHAMOVE_API_KEY và AHAMOVE_MOBILE trong file .env.");
        }

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id, d.order_id, d.receiver_name, d.receiver_phone, d.delivery_address,
                       d.status, d.ghn_order_code, o.total, o.delivery_fee, o.status AS order_status,
                       COALESCE((
                           SELECT TOP 1 p.payment_method
                           FROM dbo.fitfood_payments p
                           WHERE p.order_id = o.id
                           ORDER BY p.id DESC
                       ), N'COD') AS payment_method,
                       COALESCE((
                           SELECT TOP 1 p.status
                           FROM dbo.fitfood_payments p
                           WHERE p.order_id = o.id
                           ORDER BY p.id DESC
                       ), N'Chưa thanh toán') AS payment_status
                FROM dbo.fitfood_deliveries d
                JOIN dbo.fitfood_orders o ON o.id = d.order_id
                WHERE d.id = ?
                """, deliveryId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy phiếu giao hàng #" + deliveryId);
        }
        Map<String, Object> d = rows.get(0);
        String existingCode = str(d.get("ghn_order_code"));
        if (!existingCode.isBlank()) {
            throw new IllegalStateException("Đơn đã có mã vận đơn Ahamove: " + existingCode);
        }

        long orderId = ((Number) d.get("order_id")).longValue();
        String toName = str(d.get("receiver_name"));
        String toPhone = str(d.get("receiver_phone")).replaceAll("[^0-9]", "");
        if (toPhone.length() < 9) {
            toPhone = "0901234567";
        }
        String toAddress = str(d.get("delivery_address"));
        if (toAddress.isBlank()) {
            toAddress = "Hải Phòng";
        }

        BigDecimal total = d.get("total") instanceof BigDecimal bd ? bd : BigDecimal.ZERO;
        String payMethod = str(d.get("payment_method"));
        String payStatus = str(d.get("payment_status"));
        int codAmount = ("COD".equalsIgnoreCase(payMethod) && !"Đã thanh toán".equalsIgnoreCase(payStatus))
                ? Math.max(0, total.intValue())
                : 0;

        double[] destCoords = resolveDestLatLng(toAddress);

        List<Map<String, Object>> orderItems = jdbc.queryForList("""
                SELECT id, product_name, quantity, unit_price
                FROM dbo.fitfood_order_items
                WHERE order_id = ?
                """, orderId);
        List<Map<String, Object>> ahaItems = new ArrayList<>();
        for (Map<String, Object> oi : orderItems) {
            int q = Math.max(1, ((Number) oi.get("quantity")).intValue());
            int price = oi.get("unit_price") instanceof BigDecimal b ? b.intValue() : 50000;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("_id", String.valueOf(oi.get("id")));
            item.put("num", q);
            item.put("name", str(oi.get("product_name")));
            item.put("price", price);
            ahaItems.add(item);
        }
        if (ahaItems.isEmpty()) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("_id", "FF-" + orderId);
            fallback.put("num", 1);
            fallback.put("name", "Đơn hàng FITFOOD #" + orderId);
            fallback.put("price", Math.max(10000, total.intValue()));
            ahaItems.add(fallback);
        }

        Map<String, Object> pickupPoint = new LinkedHashMap<>();
        pickupPoint.put("lat", storeLat);
        pickupPoint.put("lng", storeLng);
        pickupPoint.put("address", fromAddress);
        pickupPoint.put("name", fromName);
        pickupPoint.put("mobile", mobile.trim());
        pickupPoint.put("remarks", "Lấy đơn FITFOOD #" + orderId);

        Map<String, Object> dropoffPoint = new LinkedHashMap<>();
        dropoffPoint.put("lat", destCoords[0]);
        dropoffPoint.put("lng", destCoords[1]);
        dropoffPoint.put("address", toAddress);
        dropoffPoint.put("name", toName.isBlank() ? "Khách hàng FITFOOD" : toName);
        dropoffPoint.put("mobile", toPhone);
        dropoffPoint.put("cod", codAmount);
        dropoffPoint.put("item_value", Math.max(10000, total.intValue()));
        dropoffPoint.put("tracking_number", "FF-" + orderId + "-" + deliveryId);
        dropoffPoint.put("remarks", "Giao đồ ăn nóng FITFOOD #" + orderId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_time", 0);
        payload.put("path", List.of(pickupPoint, dropoffPoint));
        payload.put("service_id", serviceId == null || serviceId.isBlank() ? "HPH-BIKE" : serviceId.trim());
        payload.put("payment_method", "CASH");
        payload.put("remarks", "Đơn đồ ăn FITFOOD #" + orderId);
        payload.put("items", ahaItems);

        JsonNode data = postAhamove("/orders", payload);
        String orderCode = data.path("order_id").asText("");
        if (orderCode.isBlank()) {
            orderCode = data.path("_id").asText("");
        }
        if (orderCode.isBlank()) {
            throw new IllegalStateException("Ahamove Staging không trả về mã vận đơn.");
        }

        String ahaStatus = data.path("status").asText("ASSIGNING");
        JsonNode orderNode = data.path("order");
        BigDecimal fee = orderNode.has("total_pay")
                ? BigDecimal.valueOf(orderNode.path("total_pay").asDouble(0))
                : (data.has("total_pay") ? BigDecimal.valueOf(data.path("total_pay").asDouble(0)) : null);

        long durationSec = orderNode.path("duration").asLong(0);
        Timestamp expectedTs = durationSec > 0
                ? Timestamp.valueOf(LocalDateTime.now(VN_ZONE).plusMinutes(Math.max(15L, Math.round(durationSec / 60.0) + 10L)))
                : estimateFoodDeliveryTime(toAddress);

        String localStatus = mapAhamoveToLocalStatus(ahaStatus);
        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_order_code = ?,
                    ghn_status = ?,
                    ghn_expected_delivery = ?,
                    ghn_fee = ?,
                    ghn_synced_at = SYSDATETIME(),
                    status = CASE WHEN status = N'Chờ giao' THEN ? ELSE status END,
                    sent_at = COALESCE(sent_at, SYSDATETIME())
                WHERE id = ?
                """, orderCode, ahaStatus, expectedTs, fee, localStatus, deliveryId);

        jdbc.update("""
                UPDATE dbo.fitfood_orders
                SET status = N'Đang giao'
                WHERE id = ? AND status = N'Đang xử lý'
                """, orderId);

        return orderCode;
    }

    public String syncSandboxOrderStatus(long deliveryId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình AHAMOVE_API_KEY và AHAMOVE_MOBILE trong file .env.");
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, order_id, ghn_order_code
                FROM dbo.fitfood_deliveries
                WHERE id = ?
                """, deliveryId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy phiếu giao #" + deliveryId);
        }
        String code = str(rows.get(0).get("ghn_order_code"));
        if (code.isBlank()) {
            throw new IllegalStateException("Phiếu giao chưa có mã vận đơn Ahamove.");
        }
        long orderId = ((Number) rows.get(0).get("order_id")).longValue();

        JsonNode data = getAhamove("/orders/" + code);
        String ahaStatus = data.path("status").asText("ASSIGNING");
        String localStatus = mapAhamoveToLocalStatus(ahaStatus);

        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_status = ?,
                    ghn_synced_at = SYSDATETIME(),
                    status = ?,
                    delivered_at = CASE WHEN ? = N'Đã giao' AND delivered_at IS NULL THEN SYSDATETIME() ELSE delivered_at END
                WHERE id = ?
                """, ahaStatus, localStatus, localStatus, deliveryId);

        if ("Đã giao".equals(localStatus)) {
            markOrderCompletedAndPaid(orderId);
        } else if ("Đang giao".equals(localStatus)) {
            jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Đang giao' WHERE id = ? AND status = N'Đang xử lý'", orderId);
        }
        return code + " · " + localStatus;
    }

    private void markOrderCompletedAndPaid(long orderId) {
        jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Hoàn thành' WHERE id = ? AND status IN (N'Đang xử lý', N'Đang giao')", orderId);
        jdbc.update("""
                UPDATE dbo.fitfood_payments
                SET status = N'Đã thanh toán',
                    paid_at = COALESCE(paid_at, SYSDATETIME())
                WHERE order_id = ?
                  AND status <> N'Đã thanh toán'
                """, orderId);
    }

    public String advanceSandboxDemoStatus(long deliveryId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, order_id, ghn_order_code, ghn_status, status
                FROM dbo.fitfood_deliveries
                WHERE id = ?
                """, deliveryId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Không tìm thấy phiếu giao #" + deliveryId);
        }
        Map<String, Object> row = rows.get(0);
        String code = str(row.get("ghn_order_code"));
        if (code.isBlank()) {
            throw new IllegalStateException("Phiếu giao chưa có mã vận đơn Ahamove.");
        }
        long orderId = ((Number) row.get("order_id")).longValue();
        String currentStatus = str(row.get("status"));
        if ("Đã giao".equals(currentStatus) || "Giao thất bại".equals(currentStatus)) {
            throw new IllegalStateException("Phiếu giao đã kết thúc.");
        }

        String nextAhaStatus = "Chờ giao".equals(currentStatus) ? "IN PROCESS" : "COMPLETED";
        String nextLocalStatus = mapAhamoveToLocalStatus(nextAhaStatus);

        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_status = ?,
                    ghn_synced_at = SYSDATETIME(),
                    status = ?,
                    sent_at = COALESCE(sent_at, SYSDATETIME()),
                    delivered_at = CASE WHEN ? = N'Đã giao' AND delivered_at IS NULL THEN SYSDATETIME() ELSE delivered_at END
                WHERE id = ?
                """, nextAhaStatus, nextLocalStatus, nextLocalStatus, deliveryId);

        if ("Đã giao".equals(nextLocalStatus)) {
            markOrderCompletedAndPaid(orderId);
        } else if ("Đang giao".equals(nextLocalStatus)) {
            jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Đang giao' WHERE id = ? AND status IN (N'Chờ xác nhận', N'Đang xử lý')", orderId);
        }
        return code + " · " + nextLocalStatus;
    }

    public String syncAllActiveSandboxOrders() {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình AHAMOVE_API_KEY và AHAMOVE_MOBILE trong file .env.");
        }
        List<Long> ids = jdbc.queryForList("""
                SELECT id
                FROM dbo.fitfood_deliveries
                WHERE ghn_order_code IS NOT NULL
                  AND LTRIM(RTRIM(ghn_order_code)) <> ''
                  AND status IN (N'Chờ giao', N'Đang giao')
                ORDER BY id DESC
                """, Long.class);
        if (ids.isEmpty()) {
            return "Không có đơn Ahamove nào đang chờ/đang giao cần đồng bộ.";
        }
        int synced = 0;
        String lastError = null;
        for (Long id : ids) {
            try {
                syncSandboxOrderStatus(id);
                synced++;
            } catch (Exception ex) {
                lastError = ex.getMessage();
            }
        }
        if (synced == 0 && lastError != null) {
            throw new IllegalStateException("Không thể đồng bộ đơn Ahamove: " + lastError);
        }
        return "Đã đồng bộ " + synced + "/" + ids.size() + " đơn Ahamove Staging.";
    }

    private String mapAhamoveToLocalStatus(String ahaStatus) {
        String s = ahaStatus == null ? "" : ahaStatus.trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "COMPLETED" -> "Đã giao";
            case "CANCELLED", "FAILED" -> "Giao thất bại";
            case "IDLE" -> "Chờ giao";
            default -> "Đang giao";
        };
    }

    private double[] resolveDestLatLng(String address) {
        try {
            double[] coords = shippingService.getCoordinates(address);
            if (coords != null && coords.length >= 2) {
                // getCoordinates trả [lng, lat]
                double lat = coords[1];
                double lng = coords[0];
                if (lat >= 20.5 && lat <= 21.2 && lng >= 106.2 && lng <= 107.2) {
                    return new double[] { lat, lng };
                }
            }
        } catch (Exception ignored) {
            // Dùng tọa độ mặc định nội thành Hải Phòng nếu không định vị được
        }
        return new double[] { 20.8561, 106.6822 };
    }

    private synchronized String getBearerToken(boolean forceRefresh) {
        if (!forceRefresh && cachedToken != null && !cachedToken.isBlank()
                && tokenFetchedAt.plus(Duration.ofHours(6)).isAfter(Instant.now())) {
            return cachedToken;
        }
        try {
            String json = mapper.writeValueAsString(Map.of(
                    "mobile", mobile.trim(),
                    "api_key", apiKey.trim()
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl.replaceAll("/+$", "") + "/accounts/token"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode root = mapper.readTree(res.body());
            if (res.statusCode() >= 400) {
                String msg = root.path("description").asText(root.path("title").asText("HTTP " + res.statusCode()));
                throw new IllegalStateException("Ahamove Auth: " + msg);
            }
            String tok = root.path("token").asText("");
            if (tok.isBlank()) {
                throw new IllegalStateException("Ahamove không trả về token.");
            }
            cachedToken = tok;
            tokenFetchedAt = Instant.now();
            return tok;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Không thể xác thực Ahamove Staging: " + e.getMessage(), e);
        }
    }

    private JsonNode getAhamove(String path) {
        return sendAhamove("GET", path, null, false);
    }

    private JsonNode postAhamove(String path, Object body) {
        return sendAhamove("POST", path, body, false);
    }

    private JsonNode sendAhamove(String method, String path, Object body, boolean retriedAuth) {
        try {
            String bearer = getBearerToken(retriedAuth);
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl.replaceAll("/+$", "") + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + bearer)
                    .header("Accept", "application/json");
            if ("POST".equals(method)) {
                String json = mapper.writeValueAsString(body);
                b.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json));
            } else {
                b.GET();
            }
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 401 && !retriedAuth) {
                return sendAhamove(method, path, body, true);
            }
            JsonNode root = mapper.readTree(res.body());
            if (res.statusCode() >= 400) {
                String msg = root.path("description").asText(root.path("title").asText("Lỗi Ahamove (HTTP " + res.statusCode() + ")"));
                throw new IllegalStateException("Ahamove Staging: " + msg);
            }
            return root;
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Không thể kết nối Ahamove Staging: " + e.getMessage(), e);
        }
    }

    /**
     * Tính thời gian giao đồ ăn dự kiến theo quãng đường thực tế và tốc độ xe máy trung bình (30 km/h) + 10 phút nhận/giao món.
     */
    private Timestamp estimateFoodDeliveryTime(String address) {
        double distanceKm = 4.0;
        try {
            Object raw = shippingService.calculateByAddress(address).get("distanceKm");
            if (raw instanceof Number n && n.doubleValue() > 0) {
                distanceKm = n.doubleValue();
            }
        } catch (Exception ignored) {
            // Giữ quãng đường mặc định 4 km nếu không định vị được địa chỉ
        }
        long minutes = Math.max(15L, Math.round((distanceKm / 30.0) * 60.0 + 10.0));
        return Timestamp.valueOf(LocalDateTime.now(VN_ZONE).plusMinutes(minutes));
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
