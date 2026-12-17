package com.fitfood.shipping;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

@Service
public class ShippingService {

        @Value("${shipping.api-key}")
        private String apiKey;

        @Value("${shipping.api-url}")
        private String apiUrl;

        @Value("${shipping.store-latitude}")
        private double storeLatitude;

        @Value("${shipping.store-longitude}")
        private double storeLongitude;

        @Value("${shipping.base-fee}")
        private long baseFee;

        @Value("${shipping.base-distance}")
        private double baseDistance;

        @Value("${shipping.price-per-km}")
        private long pricePerKm;

        @Value("${shipping.max-distance}")
        private double maxDistance;

        private final RestClient restClient;

        public ShippingService() {
                var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
                factory.setConnectTimeout(2000);
                factory.setReadTimeout(5000);
                restClient = RestClient.builder().requestFactory(factory).build();
        }

        // 1. Chuyen dia chi khach hang thanh toa do (co tim lui dan neu nha moi xay / ngo nho)
        public double[] getCoordinates(String address) {

                if (address == null || address.isBlank()) {
                        throw new IllegalArgumentException(
                                        "Vui lòng nhập địa chỉ giao hàng");
                }

                List<String> candidates = buildFallbackAddresses(address);
                RestClientException lastError = null;

                for (String candidate : candidates) {
                        var uri = UriComponentsBuilder
                                        .fromUriString(apiUrl + "/pelias/v1/search")
                                        .queryParam("text", "{address}")
                                        .queryParam("boundary.country", "VNM")
                                        .queryParam("size", 1)
                                        .encode()
                                        .buildAndExpand(candidate)
                                        .toUri();

                        try {
                                Map response = restClient.get()
                                                .uri(uri)
                                                .header("Authorization", apiKey)
                                                .retrieve()
                                                .body(Map.class);

                                List features = response == null
                                                ? null
                                                : (List) response.get("features");

                                if (features != null && !features.isEmpty()) {
                                        Map feature = (Map) features.get(0);
                                        Map geometry = (Map) feature.get("geometry");
                                        List coordinates = (List) geometry.get("coordinates");
                                        double longitude = ((Number) coordinates.get(0)).doubleValue();
                                        double latitude = ((Number) coordinates.get(1)).doubleValue();
                                        return new double[] { longitude, latitude };
                                }
                        } catch (RestClientException e) {
                                lastError = e;
                        }
                }

                if (lastError != null) {
                        throw new IllegalStateException(
                                        "Không thể kết nối API tìm địa chỉ", lastError);
                }
                throw new IllegalArgumentException(
                                "Không tìm thấy địa chỉ giao hàng");
        }

        private List<String> buildFallbackAddresses(String address) {
                java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
                String trimmed = address.trim();
                set.add(trimmed);

                String[] rawParts = trimmed.split(",");
                java.util.List<String> parts = new java.util.ArrayList<>();
                for (String p : rawParts) {
                        String tp = p.trim();
                        if (!tp.isEmpty()) {
                                parts.add(tp);
                        }
                }

                if (!parts.isEmpty()) {
                        // Bo so nha / ngo o dau cau (vd: "999 Ngo 5 Lach Tray" -> "Lach Tray")
                        String withoutNumber = parts.get(0)
                                        .replaceFirst("^(?i)(số\\s*)?[0-9a-zA-Z/.-]+\\s+", "")
                                        .trim();
                        if (!withoutNumber.isEmpty() && !withoutNumber.equals(parts.get(0))) {
                                java.util.List<String> alt = new java.util.ArrayList<>(parts);
                                alt.set(0, withoutNumber);
                                set.add(String.join(", ", alt));
                        }
                }

                // Lui dan: bo phan chi tiet o dau cho toi phuong/xa -> tinh/thanh
                for (int i = 1; i < parts.size(); i++) {
                        set.add(String.join(", ", parts.subList(i, parts.size())));
                }

                return new java.util.ArrayList<>(set);
        }

        public record WardRate(String code, String name, double km, BigDecimal fee) {}

        public List<WardRate> wardRates() {
                return HaiPhongWard.ALL.stream().map(ward -> new WardRate(ward.code(), ward.name(), ward.km(),
                                ward.km() > maxDistance ? null : calculateShippingFee(ward.km()))).toList();
        }

        // GPS endpoint only. Checkout uses the local ward table.
        public double getDistanceKm(
                        double customerLongitude,
                        double customerLatitude) {

                var uri = UriComponentsBuilder
                                .fromUriString(
                                                apiUrl + "/openrouteservice/v2/directions/driving-car")
                                .queryParam(
                                                "start",
                                                storeLongitude + "," + storeLatitude)
                                .queryParam(
                                                "end",
                                                customerLongitude + "," + customerLatitude)
                                .build()
                                .toUri();

                try {
                        Map response = restClient.get()
                                        .uri(uri)
                                        .header("Authorization", apiKey)
                                        .retrieve()
                                        .body(Map.class);

                        List features = response == null
                                        ? null
                                        : (List) response.get("features");

                        if (features == null || features.isEmpty()) {
                                throw new IllegalArgumentException(
                                                "Không tìm thấy tuyến đường giao hàng");
                        }

                        Map feature = (Map) features.get(0);
                        Map properties = (Map) feature.get("properties");
                        Map summary = (Map) properties.get("summary");

                        double distanceMeters = ((Number) summary.get("distance")).doubleValue();

                        return distanceMeters / 1000.0;

                } catch (RestClientException e) {
                        throw new IllegalStateException(
                                        "Không thể tính khoảng cách giao hàng", e);
                }
        }

        // 3. Tinh phi ship theo so km
        public BigDecimal calculateShippingFee(double distanceKm) {

                if (!Double.isFinite(distanceKm) || distanceKm < 0) {
                        throw new IllegalArgumentException(
                                        "Khoảng cách không hợp lệ");
                }

                if (distanceKm > maxDistance) {
                        throw new IllegalArgumentException(
                                        "Khoảng cách thực tế: " + distanceKm
                                                        + " km. Giới hạn giao hàng: "
                                                        + maxDistance + " km");
                }

                long extraKm = (long) Math.ceil(
                                Math.max(0, distanceKm - baseDistance));

                long fee = baseFee + extraKm * pricePerKm;

                return BigDecimal.valueOf(fee);
        }

        public Map<String, Object> calculateByAddress(String address) {
                // Street descriptions may contain commas. Only the final ward and city determine the tariff.
                String value = address == null ? "" : address.strip();
                int city = value.lastIndexOf(',');
                int wardStart = value.lastIndexOf(',', city - 1);
                if (wardStart < 1 || value.substring(0, wardStart).strip().length() < 3
                                || !value.substring(city + 1).strip().matches("(?iu)(Thành phố )?Hải Phòng")) {
                        throw new IllegalArgumentException("Vui lòng nhập địa chỉ và chọn phường/xã tại Hải Phòng.");
                }
                String name = value.substring(wardStart + 1, city).strip();
                var ward = HaiPhongWard.ALL.stream().filter(w -> w.name().equalsIgnoreCase(name)).findFirst()
                                .orElseThrow(() -> new IllegalArgumentException("Vui lòng chọn lại phường/xã."));
                return Map.of("distanceKm", ward.km(), "shippingFee", calculateShippingFee(ward.km()),
                                "matchedAddress", ward.name(), "precision", "ward", "approximate", true);
        }

        // 5. Chuyển tọa độ GPS thành thông tin hành chính
        public Map<String, Object> reverseGeocode(
                        double lat, double lng) {

                var uri = UriComponentsBuilder
                                .fromUriString(apiUrl + "/pelias/v1/reverse")
                                .queryParam("point.lat", lat)
                                .queryParam("point.lon", lng)
                                .queryParam("boundary.country", "VNM")
                                .queryParam("size", 1)
                                .build()
                                .toUri();

                Map response = restClient.get()
                                .uri(uri)
                                .header("Authorization", apiKey)
                                .retrieve()
                                .body(Map.class);

                List features = response == null
                                ? null
                                : (List) response.get("features");

                if (features == null || features.isEmpty()) {
                        throw new IllegalArgumentException(
                                        "Không tìm thấy thông tin vị trí");
                }

                Map feature = (Map) features.get(0);

                Map<String, Object> properties = (Map<String, Object>) feature.get("properties");

                return properties;
        }

        // 6. Tính phí ship trực tiếp bằng tọa độ GPS
        public Map<String, Object> calculateByLocation(
                        double lat, double lng) {

                if (!Double.isFinite(lat)
                                || !Double.isFinite(lng)
                                || lat < -90 || lat > 90
                                || lng < -180 || lng > 180) {

                        throw new IllegalArgumentException(
                                        "Tọa độ không hợp lệ");
                }

                double distanceKm = getDistanceKm(lng, lat);

                BigDecimal shippingFee = calculateShippingFee(distanceKm);

                return Map.of(
                                "distanceKm", Math.round(distanceKm * 100.0) / 100.0,
                                "shippingFee", shippingFee);
        }
}
