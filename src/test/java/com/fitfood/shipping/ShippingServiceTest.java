package com.fitfood.shipping;

import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import java.math.BigDecimal;
import org.springframework.core.io.ClassPathResource;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class ShippingServiceTest {
    private final ShippingService service = new ShippingService();

    @BeforeEach void configure() {
        ReflectionTestUtils.setField(service, "baseFee", 10000L);
        ReflectionTestUtils.setField(service, "baseDistance", 2.0);
        ReflectionTestUtils.setField(service, "pricePerKm", 5000L);
        ReflectionTestUtils.setField(service, "maxDistance", 100.0);
    }

    @Test void tariffBoundaries() {
        assertEquals(BigDecimal.valueOf(10000), service.calculateShippingFee(0));
        assertEquals(BigDecimal.valueOf(10000), service.calculateShippingFee(2));
        assertEquals(BigDecimal.valueOf(15000), service.calculateShippingFee(2.001));
        assertEquals(BigDecimal.valueOf(15000), service.calculateShippingFee(3));
        assertEquals(BigDecimal.valueOf(500000), service.calculateShippingFee(100));
        for (double km : new double[]{-1, Double.NaN, 100.001})
            assertThrows(IllegalArgumentException.class, () -> service.calculateShippingFee(km));
    }

    @Test void ratesAgreeWithCheckoutForEveryWard() {
        var rates = service.wardRates();
        assertEquals(114, rates.size());
        assertEquals(114, rates.stream().map(ShippingService.WardRate::code).distinct().count());
        assertEquals(113, rates.stream().filter(rate -> rate.fee() != null).count());
        for (var rate : rates) {
            var address = "Ngõ 1, số 5, " + rate.name() + ", Thành phố Hải Phòng";
            if (rate.fee() == null) {
                assertThrows(IllegalArgumentException.class, () -> service.calculateByAddress(address));
            } else {
                assertEquals(rate.fee(), service.calculateByAddress(address).get("shippingFee"));
            }
        }
        assertEquals(BigDecimal.valueOf(40000), service.calculateByAddress(
                "Số 250 Lạch Tray, Phường Lê Chân, Thành phố Hải Phòng").get("shippingFee"));
        assertThrows(IllegalArgumentException.class, () -> service.calculateByAddress("Đường thiếu phường"));
        assertThrows(IllegalArgumentException.class, () -> service.calculateByAddress("Số 1, Xã lạ, Hải Phòng"));
    }

    @Test void checkoutEmbedsPricesInWardOptions() throws Exception {
        var template = new ClassPathResource("templates/cart.html").getContentAsString(StandardCharsets.UTF_8);
        int start = template.indexOf("<div class=\"fitfood-address-area\"");
        String area = template.substring(start, template.indexOf("<div style=\"margin-bottom: 12px", start));
        var context = new Context();
        context.setVariable("wardRates", service.wardRates());
        context.setVariable("customerAddress", "Số 250 Lạch Tray, Phường Lê Chân, Thành phố Hải Phòng");
        String html = new SpringTemplateEngine().process(area, context);
        assertEquals(113, html.split("data-fee=").length - 1);
        assertTrue(html.contains("data-fee=\"40000\""));
        assertTrue(html.contains("value=\"11383\""));
    }
}
