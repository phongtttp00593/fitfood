package com.fitfood.promotion;

import com.fitfood.controller.HomeController.MenuPageProductWithStock;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;
import static org.junit.jupiter.api.Assertions.*;

class CampaignTemplateTest {
    @Test
    void renderScheduleAndFlashSale() {
        var engine = new SpringTemplateEngine();
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        engine.setTemplateResolver(resolver);
        var request = new MockHttpServletRequest();
        var app = JakartaServletWebApplication.buildApplication(request.getServletContext());
        var context = new WebContext(app.buildExchange(request, new MockHttpServletResponse()));
        var start = LocalDateTime.of(2026,12,16,10,0);
        var sale = new CampaignService.Campaign(1,"Lunch",20,start,start.plusHours(1),true,true,false,List.of(5L));
        context.setVariable("campaigns",List.of(sale));
        context.setVariable("dishes",List.of(new CampaignService.Target(5,"Salad")));
        context.setVariable("categories",List.of());
        context.setVariable("campaignStatuses",Map.of(5L, "Đang flash sale"));
        assertTrue(engine.process("admin-campaigns",Set.of("main"),context).contains("Lunch"));
        var campaignPage = engine.process("admin-campaigns",Set.of("main"),context);
        assertTrue(campaignPage.contains("Đang flash sale"));
        assertTrue(campaignPage.contains("data-on-sale=\"true\""));
        context.setVariable("campaignStatuses",Map.of());
        context.setVariable("current",sale);
        assertTrue(engine.process("admin-campaigns",Set.of("main"),context).contains("checked"));
        context.setVariable("products",List.of(new MenuPageProductWithStock(5L,"Salad","Fresh",
                BigDecimal.valueOf(52000),"52.000đ","/a.jpg","Lunch",10)));
        context.setVariable("deals",Map.of(5L,new CampaignService.Deal("Lunch",20,true,12345,BigDecimal.valueOf(65000))));
        var menu = engine.process("menu",Set.of("#menuGrid"),context);
        assertTrue(menu.contains("data-sale-end=\"12345\"") && menu.contains("65.000đ") && menu.contains("52.000đ"));
        context.setVariable("deals",Map.of());
        assertFalse(engine.process("menu",Set.of("#menuGrid"),context).contains("data-sale-end"));
    }
}
