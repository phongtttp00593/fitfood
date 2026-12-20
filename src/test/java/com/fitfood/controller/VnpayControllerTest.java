package com.fitfood.controller;

import com.fitfood.combo.ComboService;
import com.fitfood.order.OrderConfirmationEmailService;
import com.fitfood.payment.VnpayService;
import com.fitfood.promotion.PromotionUsageService;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "fitfood.testVnpay", matches = "true")
class VnpayControllerTest {
    private final VnpayService gateway = mock(VnpayService.class);
    private final OrderConfirmationEmailService email = mock(OrderConfirmationEmailService.class);
    private JdbcTemplate db;
    private VnpayController controller;

    // All SQL runs against session-local temporary tables on one connection.
    private void runScenario(Runnable scenario) throws Exception {
        Properties config = new Properties();
        try (var stream = new ClassPathResource("application.properties").getInputStream()) {
            config.load(stream);
        }
        String url = config.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:sqlserver://localhost:1433;databaseName=FITFOOD;"));
        try (var source = new SingleConnectionDataSource(url, config.getProperty("spring.datasource.username"),
                config.getProperty("spring.datasource.password"), true)) {
            db = new JdbcTemplate(source) {
                @Override public int update(String sql, Object... args) {
                    return super.update(sql.replace("dbo.", "#"), args);
                }
                @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                    return super.query(sql.replace("dbo.", "#"), mapper, args);
                }
                @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
                    return super.queryForList(sql.replace("dbo.", "#"), args);
                }
            };
            db.execute("""
                CREATE TABLE #fitfood_orders(id bigint,user_id bigint,status nvarchar(50));
                INSERT #fitfood_orders VALUES(1,2,N'Chờ xác nhận');
                CREATE TABLE #fitfood_payments(id bigint,order_id bigint,amount decimal(18,2),status nvarchar(50),
                    transaction_code varchar(30),payment_method varchar(20),paid_at datetime2);
                INSERT #fitfood_payments VALUES(3,1,50000,N'Chưa thanh toán','1_9','VNPAY',NULL);
                CREATE TABLE #fitfood_carts(id bigint,user_id bigint);
                INSERT #fitfood_carts VALUES(7,2);
                CREATE TABLE #fitfood_cart_items(id bigint,cart_id bigint,product_id bigint,quantity int,variant_options varchar(20));
                INSERT #fitfood_cart_items VALUES(10,7,5,2,'1:1'),(11,7,5,1,'2:1'),(12,7,6,3,NULL);
                CREATE TABLE #fitfood_order_items(id bigint,order_id bigint,product_id bigint,quantity int,
                    source_cart_item_id bigint,combo_id bigint,combo_returned bit,product_name nvarchar(80));
                INSERT #fitfood_order_items VALUES(21,1,5,2,10,NULL,0,N'Món'),(22,1,6,1,12,8,0,N'Combo'),
                    (23,1,5,9,NULL,NULL,0,N'Gói ăn: A');
                CREATE TABLE #fitfood_products(id bigint,stock int);
                INSERT #fitfood_products VALUES(5,10),(6,20);
                CREATE TABLE #fitfood_combos(id bigint,sold int);
                INSERT #fitfood_combos VALUES(8,1);
                CREATE TABLE #fitfood_combo_order_dishes(item_id bigint,product_id bigint,portions int);
                INSERT #fitfood_combo_order_dishes VALUES(22,6,2);
                CREATE TABLE #fitfood_order_toppings(order_id bigint,option_id bigint,quantity int);
                INSERT #fitfood_order_toppings VALUES(1,42,3);
                CREATE TABLE #food_variant_options(id bigint,stock int);
                INSERT #food_variant_options VALUES(42,7);
                CREATE TABLE #fitfood_deliveries(order_id bigint,status nvarchar(50));
                INSERT #fitfood_deliveries VALUES(1,N'Chờ giao');
                """);
            var promotions = mock(PromotionUsageService.class);
            controller = new VnpayController(db, gateway, email, promotions,
                    new OrderCancellationService(db, new ComboService(db), new ToppingStock(db), promotions));
            when(gateway.isValidSignature(anyMap())).thenReturn(true);
            scenario.run();
        }
    }

    private Map<String,String> notifyGateway(String code, String status, boolean ipn) {
        var request = new MockHttpServletRequest();
        var params = Map.of("vnp_TxnRef","1_9","vnp_Amount","5000000",
                "vnp_ResponseCode",code,"vnp_TransactionStatus",status);
        params.forEach((k,v) -> request.addParameter(k,v));
        if (ipn) return controller.ipn(request);
        controller.paymentReturn(params,request);
        return Map.of();
    }

    private int value(String sql) {
        return db.queryForObject("SELECT " + sql, Integer.class);
    }

    @Test void failedPaymentRestoresOnlyOnce() throws Exception {
        runScenario(() -> {
            notifyGateway("24","02",false);
            notifyGateway("24","02",true);
            assertEquals("02",notifyGateway("00","00",true).get("RspCode"));
            assertEquals(12,value("stock FROM #fitfood_products WHERE id=5"));
            assertEquals(22,value("stock FROM #fitfood_products WHERE id=6"));
            assertEquals(0,value("sold FROM #fitfood_combos"));
            assertEquals(10,value("stock FROM #food_variant_options"));
            assertEquals(0,value("COUNT(*) FROM #fitfood_deliveries"));
            assertEquals(3,value("COUNT(*) FROM #fitfood_cart_items"));
            verifyNoInteractions(email);
        });
    }

    @Test void pendingResultWaitsForFinalFailure() throws Exception {
        runScenario(() -> {
            notifyGateway("01","01",true);
            assertEquals(10,value("stock FROM #fitfood_products WHERE id=5"));
            assertEquals(1,value("COUNT(*) FROM #fitfood_orders WHERE status=N'Chờ xác nhận'"));
            notifyGateway("99","02",true);
            assertEquals(12,value("stock FROM #fitfood_products WHERE id=5"));
            assertEquals(1,value("COUNT(*) FROM #fitfood_orders WHERE status=N'Đã hủy'"));
            assertEquals(1,value("COUNT(*) FROM #fitfood_payments WHERE status=N'Thanh toán thất bại'"));
        });
    }

    @Test void successfulPaymentKeepsOtherToppingsAndExtraQuantity() throws Exception {
        runScenario(() -> {
            notifyGateway("00","00",true);
            notifyGateway("00","00",false);
            notifyGateway("99","02",true);
            assertEquals(0,value("COUNT(*) FROM #fitfood_cart_items WHERE id=10"));
            assertEquals(1,value("quantity FROM #fitfood_cart_items WHERE id=11"));
            assertEquals(2,value("quantity FROM #fitfood_cart_items WHERE id=12"));
            assertEquals(10,value("stock FROM #fitfood_products WHERE id=5"));
            verify(email).schedule(1L);
        });
    }
}
