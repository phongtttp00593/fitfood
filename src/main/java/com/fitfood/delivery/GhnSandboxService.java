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
import java.text.Normalizer;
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

    @Value("${ghn.api-url:https://dev-online-gateway.ghn.vn}")
    private String apiUrl;

    @Value("${ghn.token:}")
    private String token;

    @Value("${ghn.shop-id:}")
    private String shopId;

    @Value("${ghn.from-name:FITFOOD Hai Phong}")
    private String fromName;

    @Value("${ghn.from-phone:0900000000}")
    private String fromPhone;

    @Value("${ghn.from-address:TD2.23 KDT Golden Point, Dong Hoa, Hai Phong}")
    private String fromAddress;

    @Value("${ghn.from-ward-name:Phường Đồng Hoà}")
    private String fromWardName;

    @Value("${ghn.from-district-name:Quận Kiến An}")
    private String fromDistrictName;

    @Value("${ghn.from-province-name:Thành phố Hải Phòng}")
    private String fromProvinceName;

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
        return token != null && !token.isBlank() && shopId != null && !shopId.isBlank();
    }

    public String getShopId() {
        return shopId == null ? "" : shopId.trim();
    }

    public String createSandboxOrder(long deliveryId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình GHN_TOKEN và GHN_SHOP_ID trong file .env (lấy tại 5sao.ghn.dev).");
        }

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT d.id, d.order_id, d.receiver_name, d.receiver_phone, d.delivery_address,
                       d.status, d.ghn_order_code, o.total, o.status AS order_status,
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
            throw new IllegalStateException("Đơn đã có mã vận đơn GHN: " + existingCode);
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

        String[] destNames = resolveAddressNames(toAddress);

        List<Map<String, Object>> orderItems = jdbc.queryForList("""
                SELECT product_name, quantity, unit_price
                FROM dbo.fitfood_order_items
                WHERE order_id = ?
                """, orderId);
        List<Map<String, Object>> ghnItems = new ArrayList<>();
        int totalQty = 0;
        for (Map<String, Object> oi : orderItems) {
            int q = Math.max(1, ((Number) oi.get("quantity")).intValue());
            int price = oi.get("unit_price") instanceof BigDecimal b ? b.intValue() : 50000;
            totalQty += q;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", str(oi.get("product_name")));
            item.put("quantity", q);
            item.put("price", price);
            item.put("weight", 350);
            ghnItems.add(item);
        }
        if (ghnItems.isEmpty()) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("name", "Đơn hàng FITFOOD #" + orderId);
            fallback.put("quantity", 1);
            fallback.put("price", Math.max(10000, total.intValue()));
            fallback.put("weight", 500);
            ghnItems.add(fallback);
            totalQty = 1;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("payment_type_id", 2);
        payload.put("note", "FITFOOD #" + orderId);
        payload.put("required_note", "CHOXEMHANGKHONGTHU");
        payload.put("client_order_code", "FF-" + orderId + "-" + deliveryId);
        payload.put("from_name", fromName);
        payload.put("from_phone", fromPhone);
        payload.put("from_address", fromAddress);
        payload.put("from_ward_name", fromWardName);
        payload.put("from_district_name", fromDistrictName);
        payload.put("from_province_name", fromProvinceName);
        payload.put("to_name", toName.isBlank() ? "Khách hàng FITFOOD" : toName);
        payload.put("to_phone", toPhone);
        payload.put("to_address", toAddress);
        payload.put("to_ward_name", destNames[2]);
        payload.put("to_district_name", destNames[1]);
        payload.put("to_province_name", destNames[0]);
        payload.put("cod_amount", codAmount);
        payload.put("content", "Đồ ăn lành mạnh FITFOOD #" + orderId);
        payload.put("weight", Math.min(20000, Math.max(300, totalQty * 350)));
        payload.put("length", 25);
        payload.put("width", 20);
        payload.put("height", 15);
        payload.put("service_type_id", 2);
        payload.put("items", ghnItems);

        JsonNode data;
        try {
            data = postGhn("/shiip/public-api/v2/shipping-order/create", payload);
        } catch (IllegalStateException ex) {
            String msg = ex.getMessage() == null ? "" : ex.getMessage();
            if (msg.contains("ward") || msg.contains("WARD_NAME_NOT_VALID") || msg.contains("CONVERT_FAIL")) {
                payload.put("to_province_name", "Thành phố Hải Phòng");
                payload.put("to_district_name", "Quận Ngô Quyền");
                payload.put("to_ward_name", "Phường Lạch Tray");
                data = postGhn("/shiip/public-api/v2/shipping-order/create", payload);
            } else {
                throw ex;
            }
        }
        String orderCode = data.path("order_code").asText("");
        if (orderCode.isBlank()) {
            throw new IllegalStateException("GHN Sandbox không trả về mã vận đơn.");
        }
        BigDecimal fee = data.has("total_fee") ? BigDecimal.valueOf(data.path("total_fee").asDouble(0)) : null;
        Timestamp expectedTs = parseIsoTimestamp(data.path("expected_delivery_time").asText(""));

        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_order_code = ?,
                    ghn_status = 'ready_to_pick',
                    ghn_expected_delivery = ?,
                    ghn_fee = ?,
                    ghn_synced_at = SYSDATETIME(),
                    status = CASE WHEN status = N'Chờ giao' THEN N'Đang giao' ELSE status END,
                    sent_at = COALESCE(sent_at, SYSDATETIME())
                WHERE id = ?
                """, orderCode, expectedTs, fee, deliveryId);

        jdbc.update("""
                UPDATE dbo.fitfood_orders
                SET status = N'Đang giao'
                WHERE id = ? AND status = N'Đang xử lý'
                """, orderId);

        return orderCode;
    }

    public String syncSandboxOrderStatus(long deliveryId) {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình GHN_TOKEN và GHN_SHOP_ID trong file .env.");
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
            throw new IllegalStateException("Phiếu giao chưa có mã vận đơn GHN.");
        }
        long orderId = ((Number) rows.get(0).get("order_id")).longValue();

        JsonNode data = postGhn("/shiip/public-api/v2/shipping-order/detail", Map.of("order_code", code));
        String ghnStatus = data.path("status").asText("ready_to_pick");
        Timestamp expectedTs = parseIsoTimestamp(data.path("leadtime").asText(""));
        String localStatus = mapGhnToLocalStatus(ghnStatus);

        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_status = ?,
                    ghn_expected_delivery = COALESCE(?, ghn_expected_delivery),
                    ghn_synced_at = SYSDATETIME(),
                    status = ?,
                    delivered_at = CASE WHEN ? = N'Đã giao' AND delivered_at IS NULL THEN SYSDATETIME() ELSE delivered_at END
                WHERE id = ?
                """, ghnStatus, expectedTs, localStatus, localStatus, deliveryId);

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
                  AND status = N'Chưa thanh toán'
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
            throw new IllegalStateException("Phiếu giao chưa có mã vận đơn GHN.");
        }
        long orderId = ((Number) row.get("order_id")).longValue();
        String currentStatus = str(row.get("status"));
        if ("Đã giao".equals(currentStatus) || "Giao thất bại".equals(currentStatus)) {
            throw new IllegalStateException("Phiếu giao đã kết thúc.");
        }

        String nextGhnStatus = "Chờ giao".equals(currentStatus) ? "delivering" : "delivered";
        String nextLocalStatus = mapGhnToLocalStatus(nextGhnStatus);

        jdbc.update("""
                UPDATE dbo.fitfood_deliveries
                SET ghn_status = ?,
                    ghn_synced_at = SYSDATETIME(),
                    status = ?,
                    sent_at = COALESCE(sent_at, SYSDATETIME()),
                    delivered_at = CASE WHEN ? = N'Đã giao' AND delivered_at IS NULL THEN SYSDATETIME() ELSE delivered_at END
                WHERE id = ?
                """, nextGhnStatus, nextLocalStatus, nextLocalStatus, deliveryId);

        if ("Đã giao".equals(nextLocalStatus)) {
            markOrderCompletedAndPaid(orderId);
        } else if ("Đang giao".equals(nextLocalStatus)) {
            jdbc.update("UPDATE dbo.fitfood_orders SET status = N'Đang giao' WHERE id = ? AND status IN (N'Chờ xác nhận', N'Đang xử lý')", orderId);
        }
        return code + " · " + nextLocalStatus;
    }

    public String syncAllActiveSandboxOrders() {
        if (!isConfigured()) {
            throw new IllegalStateException("Chưa cấu hình GHN_TOKEN và GHN_SHOP_ID trong file .env.");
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
            return "Không có vận đơn GHN nào đang chờ/đang giao cần đồng bộ.";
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
            throw new IllegalStateException("Không thể đồng bộ vận đơn GHN: " + lastError);
        }
        return "Đã đồng bộ " + synced + "/" + ids.size() + " vận đơn GHN Sandbox.";
    }

    private String mapGhnToLocalStatus(String ghnStatus) {
        String s = ghnStatus == null ? "" : ghnStatus.trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "delivered" -> "Đã giao";
            case "cancel", "returned", "return", "return_transporting", "return_sorting", "returning", "delivery_fail", "damage", "lost" -> "Giao thất bại";
            case "ready_to_pick" -> "Chờ giao";
            default -> "Đang giao";
        };
    }

    private String[] resolveAddressNames(String address) {
        String defProv = "Thành phố Hải Phòng";
        String defDist = "Quận Ngô Quyền";
        String defWard = "Phường Lạch Tray";
        try {
            String enrichedAddress = address;
            try {
                double[] coords = shippingService.getCoordinates(address);
                Map<String, Object> geo = shippingService.reverseGeocode(coords[1], coords[0]);
                String region = str(geo.get("region"));
                String county = str(geo.get("county"));
                String locality = str(geo.get("locality"));
                String joined = String.join(", ", locality, county, region);
                if (!joined.replace(",", "").isBlank()) {
                    enrichedAddress = address + ", " + joined;
                }
            } catch (Exception ignored) {
                // Nếu OpenRouteService chưa trả thêm thông tin quận/huyện thì dùng trực tiếp địa chỉ gốc
            }
            String normAddr = normalize(enrichedAddress);
            JsonNode provinces = getGhn("/shiip/public-api/master-data/province");
            Integer provinceId = null;
            String provinceName = defProv;
            for (JsonNode p : provinces) {
                String pname = p.path("ProvinceName").asText("");
                String normP = normalize(pname).replace("thanh pho ", "").replace("tinh ", "").trim();
                if (!normP.isEmpty() && normAddr.contains(normP)) {
                    provinceId = p.path("ProvinceID").asInt();
                    provinceName = pname.startsWith("Thành phố") || pname.startsWith("Tỉnh")
                            ? pname
                            : ("Hà Nội".equalsIgnoreCase(pname) || "Hải Phòng".equalsIgnoreCase(pname) || "Đà Nẵng".equalsIgnoreCase(pname) || "Cần Thơ".equalsIgnoreCase(pname) || "Hồ Chí Minh".equalsIgnoreCase(pname)
                                ? "Thành phố " + pname
                                : "Tỉnh " + pname);
                    break;
                }
            }
            if (provinceId == null) {
                return new String[] { defProv, defDist, defWard };
            }
            JsonNode districts = postGhn("/shiip/public-api/master-data/district", Map.of("province_id", provinceId));
            Integer districtId = null;
            String districtName = defDist;
            for (JsonNode d : districts) {
                String dname = d.path("DistrictName").asText("");
                String shortD = normalize(dname).replace("quan ", "").replace("huyen ", "").replace("thi xa ", "").replace("thanh pho ", "").trim();
                if (!shortD.isEmpty() && normAddr.contains(shortD)) {
                    districtId = d.path("DistrictID").asInt();
                    districtName = dname;
                    break;
                }
            }
            if (districtId == null && districts.isArray() && !districts.isEmpty()) {
                districtId = districts.get(0).path("DistrictID").asInt();
                districtName = districts.get(0).path("DistrictName").asText(defDist);
            }
            if (districtId == null) {
                return new String[] { provinceName, defDist, defWard };
            }
            JsonNode wards = postGhn("/shiip/public-api/master-data/ward", Map.of("district_id", districtId));
            String wardName = defWard;
            if (wards.isArray() && !wards.isEmpty()) {
                wardName = wards.get(0).path("WardName").asText(defWard);
                for (JsonNode w : wards) {
                    String wname = w.path("WardName").asText("");
                    String shortW = normalize(wname).replace("phuong ", "").replace("xa ", "").replace("thi tran ", "").trim();
                    if (!shortW.isEmpty() && normAddr.contains(shortW)) {
                        wardName = wname;
                        break;
                    }
                }
            }
            return new String[] { provinceName, districtName, wardName };
        } catch (Exception e) {
            return new String[] { defProv, defDist, defWard };
        }
    }

    private JsonNode getGhn(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(apiUrl.replaceAll("/+$", "") + path))
                .timeout(Duration.ofSeconds(15))
                .header("Token", token.trim())
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        return unwrapGhnResponse(res);
    }

    private JsonNode postGhn(String path, Object body) {
        try {
            String json = mapper.writeValueAsString(body);
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl.replaceAll("/+$", "") + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Token", token.trim())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (shopId != null && !shopId.isBlank()) {
                b.header("ShopId", shopId.trim());
            }
            HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return unwrapGhnResponse(res);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Không thể kết nối GHN Sandbox: " + e.getMessage(), e);
        }
    }

    private JsonNode unwrapGhnResponse(HttpResponse<String> res) throws Exception {
        JsonNode root = mapper.readTree(res.body());
        int code = root.path("code").asInt(res.statusCode());
        if (res.statusCode() >= 400 || (code != 200 && code != 0)) {
            String msg = root.path("message").asText("Lỗi GHN Sandbox (HTTP " + res.statusCode() + ")");
            throw new IllegalStateException("GHN Sandbox: " + msg);
        }
        return root.path("data");
    }

    private static Timestamp parseIsoTimestamp(String iso) {
        if (iso == null || iso.isBlank()) {
            return null;
        }
        try {
            Instant ins = Instant.parse(iso);
            return Timestamp.valueOf(LocalDateTime.ofInstant(ins, VN_ZONE));
        } catch (Exception e) {
            return null;
        }
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).trim();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
