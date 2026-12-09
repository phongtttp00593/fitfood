package com.fitfood.shipping;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shipping")
public class ShippingController {

    private final ShippingService shippingService;

    public ShippingController(ShippingService shippingService) {
        this.shippingService = shippingService;
    }

    // Tính phí ship bằng địa chỉ nhập thủ công
    @GetMapping("/calculate")
    public ResponseEntity<?> calculateShipping(
            @RequestParam String address) {

        try {
            return ResponseEntity.ok(
                    shippingService.calculateByAddress(address));

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", e.getMessage()));

        } catch (Exception e) {
            e.printStackTrace();

            return ResponseEntity.status(502).body(
                    Map.of("error", "Không thể tính phí vận chuyển"));
        }
    }

    // Định vị GPS và tính phí ship tự động
    @GetMapping("/location")
    public ResponseEntity<?> calculateByLocation(
            @RequestParam double lat,
            @RequestParam double lng) {

        try {
            return ResponseEntity.ok(
                    shippingService.calculateByLocation(lat, lng));

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", e.getMessage()));

        } catch (Exception e) {
            e.printStackTrace();

            return ResponseEntity.status(502).body(
                    Map.of("error",
                            "Không thể xác định vị trí giao hàng"));
        }
    }
}