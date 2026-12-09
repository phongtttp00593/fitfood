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

        private final RestClient restClient = RestClient.create();

        // 1. Chuyen dia chi khach hang thanh toa do
        public double[] getCoordinates(String address) {

                if (address == null || address.isBlank()) {
                        throw new IllegalArgumentException(
                                        "Vui lòng nhập địa chỉ giao hàng");
                }

                var uri = UriComponentsBuilder
                                .fromUriString(apiUrl + "/pelias/v1/search")
                                .queryParam("text", "{address}")
                                .queryParam("boundary.country", "VNM")
                                .queryParam("size", 1)
                                .encode()
                                .buildAndExpand(address)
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
                                                "Không tìm thấy địa chỉ giao hàng");
                        }

                        Map feature = (Map) features.get(0);
                        Map geometry = (Map) feature.get("geometry");
                        List coordinates = (List) geometry.get("coordinates");

                        double longitude = ((Number) coordinates.get(0)).doubleValue();

                        double latitude = ((Number) coordinates.get(1)).doubleValue();

                        return new double[] { longitude, latitude };

                } catch (RestClientException e) {
                        throw new IllegalStateException(
                                        "Không thể kết nối API tìm địa chỉ", e);
                }
        }

        // 2. Tinh khoang cach tu quan den khach hang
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

        // 4. Tinh khoang cach va phi ship tu dia chi
        public Map<String, Object> calculateByAddress(String address) {

                double[] coordinates = getCoordinates(address);

                System.out.println("Dia chi khach: " + address);

                System.out.println("Toa do quan: "
                                + storeLatitude + ", " + storeLongitude);

                System.out.println("Toa do khach: "
                                + coordinates[1] + ", " + coordinates[0]);

                double distanceKm = getDistanceKm(
                                coordinates[0],
                                coordinates[1]);

                System.out.println("Khoang cach: " + distanceKm + " km");

                System.out.println("Gioi han: " + maxDistance + " km");

                BigDecimal shippingFee = calculateShippingFee(distanceKm);

                return Map.of(
                                "distanceKm",
                                Math.round(distanceKm * 100.0) / 100.0,
                                "shippingFee",
                                shippingFee);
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

                Map<String, Object> properties = reverseGeocode(lat, lng);

                double distanceKm = getDistanceKm(lng, lat);

                BigDecimal shippingFee = calculateShippingFee(distanceKm);

                return Map.of(
                                "province", properties.getOrDefault("region", ""),
                                "localadmin", properties.getOrDefault("localadmin", ""),
                                "locality", properties.getOrDefault("locality", ""),
                                "borough", properties.getOrDefault("borough", ""),
                                "neighbourhood", properties.getOrDefault("neighbourhood", ""),
                                "county", properties.getOrDefault("county", ""),
                                "latitude", lat,
                                "longitude", lng,
                                "distanceKm", Math.round(distanceKm * 100.0) / 100.0,
                                "shippingFee", shippingFee);
        }
}