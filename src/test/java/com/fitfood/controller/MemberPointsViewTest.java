package com.fitfood.controller;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;
import static org.junit.jupiter.api.Assertions.*;

class MemberPointsViewTest {
    @Test
    void rendersEmptyAndActiveWallet() throws Exception {
        String html = Files.readString(Path.of("src/main/resources/templates/member-points.html"));
        String main = html.substring(html.indexOf("<main"), html.indexOf("</main>") + 7)
                .replace("@{/", "@{~/");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(new StringTemplateResolver());
        var model = new Context();
        model.setVariable("page", 0);
        model.setVariable("hasNext", false);
        model.setVariable("balance", 0L);
        model.setVariable("rank", RewardTier.progress(0));
        model.setVariable("events", List.of());
        String empty = engine.process(main, model);
        assertTrue(empty.contains("Xem thực đơn"));
        assertTrue(empty.contains("Chưa có giao dịch điểm"));
        model.setVariable("balance", 12L);
        model.setVariable("rank", RewardTier.progress(600));
        model.setVariable("events", List.of(Map.of("kind","REDEEM","points",-3L,
                "order_id",7L,"event_time","14/12/2026")));
        String active = engine.process(main, model);
        assertTrue(active.contains("12.000 đ"));
        assertTrue(active.contains("-3 điểm"));
        assertFalse(active.contains("Chưa có giao dịch điểm"));
    }
}
