package com.fitfood.controller;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

import static org.junit.jupiter.api.Assertions.*;

class RewardPageTest {
    @Test
    void voucherChoiceMovesFromCartToCheckout() throws Exception {
        String cart = Files.readString(Path.of("src/main/resources/templates/cart.html"));
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(new StringTemplateResolver());
        context.setVariable("rewardTickets", List.of(
                new RewardVoucher.Ticket(42, "Voucher", 10, 10000, 80000, "", null, false)));
        context.setVariable("param", Map.of("rewardTicket", List.of("42")));
        for (String id : List.of("cartReward", "rewardTicket")) {
            int start = cart.lastIndexOf("<select", cart.indexOf("id=\"" + id + "\""));
            String html = engine.process(cart.substring(start, cart.indexOf("</select>", start) + 9), context);
            assertTrue(html.contains("data-minimum=\"80000\"") && html.contains("data-amount=\"10000\""));
            if (id.equals("rewardTicket")) {
                assertTrue(html.contains("hidden") && html.contains("selected=\"selected\""));
            } else {
                assertFalse(html.contains("hidden"));
            }
        }
    }

    private final Context context = new Context();

    private String render(String name) throws Exception {
        String html = Files.readString(Path.of("src/main/resources/templates/" + name + ".html"));
        String main = html.substring(html.indexOf("<main"), html.indexOf("</main>") + 7);
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(new StringTemplateResolver());
        return engine.process(main.replace("@{/", "@{~/"), context);
    }

    private RewardAdminService.Member sample() {
        return new RewardAdminService.Member(
                17, "Khách <mẫu>", "test@example.com", true,
                70, 125, 60, 1, 4);
    }

    @Test
    void adminDirectoryShowsCurrentTierAndFilters() throws Exception {
        context.setVariable("search", new RewardAdminService.Search(
                "Khách", RewardTier.SILVER, 1, "balance"));
        context.setVariable("tiers", RewardTier.values());
        context.setVariable("more", true);
        context.setVariable("totals", Map.of(
                "members_count", 1,
                "total_balance", 70,
                "total_earned", 125,
                "total_spent", 60));
        context.setVariable("members", List.of(sample()));
        String html = render("admin-points");
        assertTrue(html.contains("Khách &lt;mẫu&gt;"));
        assertTrue(html.contains("Bạc"));
        assertTrue(html.contains("Trang 2"));
        assertTrue(html.contains("tier=SILVER"));
    }

    @Test
    void auditEscapesReasonAndDisplaysOperator() throws Exception {
        context.setVariable("member", sample());
        context.setVariable("page", 0);
        context.setVariable("more", false);
        context.setVariable("requestId", UUID.randomUUID());
        context.setVariable("events", List.of(Map.of(
                "kind", "ADJUST",
                "points", 4,
                "event_time", "14/12/2026 10:00")));
        context.setVariable("changes", List.of(Map.of(
                "id", 33,
                "event_time", "14/12/2026 10:00",
                "admin_id", 3,
                "operator_name", "Quản trị",
                "points", 4,
                "reason", "Điều chỉnh <mẫu>")));
        String html = render("admin-points-detail");
        assertTrue(html.contains("Điều chỉnh &lt;mẫu&gt;"));
        assertTrue(html.contains("#3 · Quản trị"));
        assertTrue(html.contains("min=\"-70\""));
    }

    @Test
    void rendersWalletAndArchive() throws Exception {
        context.setVariable("rank", RewardTier.SILVER);
        context.setVariable("balance", 27L);
        context.setVariable("offers", RewardVoucher.catalogue(RewardTier.SILVER, 27));
        context.setVariable("tickets", List.of(
                new RewardVoucher.Ticket(1, "Sáng", 9, 10000, 60000, "01/12", null, false)));
        context.setVariable("archive", List.of(
                new RewardVoucher.Ticket(2, "Trưa", 18, 20000, 120000, "01/12", 22L, false),
                new RewardVoucher.Ticket(3, "Tối", 9, 10000, 60000, "02/12", null, true)));
        context.setVariable("page", 1);
        context.setVariable("more", true);
        String html = render("member-vouchers");
        assertTrue(html.contains("Đổi với 25 điểm"));
        assertTrue(html.contains("Mở ở hạng Vàng"));
        assertTrue(html.contains("Trả và nhận lại 9 điểm"));
        assertTrue(html.contains("Đơn #22"));
        assertTrue(html.contains("Đã trả và hoàn điểm"));
    }
}
