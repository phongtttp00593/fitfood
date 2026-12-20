package com.fitfood.controller;

import com.fitfood.promotion.CampaignService;
import java.time.LocalDateTime;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/promotions/campaigns")
@PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_KHUYEN_MAI')")
public class CampaignController {
    private final CampaignService service;
    private static final String BACK = "redirect:/admin/promotions/campaigns";
    public CampaignController(CampaignService service) { this.service = service; }

    @GetMapping
    public String page(@RequestParam(required=false) Long edit, Model model) {
        var campaigns = service.list();
        model.addAttribute("campaigns", campaigns);
        model.addAttribute("current", campaigns.stream().filter(c -> Long.valueOf(c.id()).equals(edit)).findFirst().orElse(null));
        model.addAttribute("dishes", service.options(false));
        model.addAttribute("campaignStatuses", service.currentCampaignStatuses(edit));
        model.addAttribute("categories", service.options(true));
        return "admin-campaigns";
    }

    @PostMapping
    public String save(@RequestParam(required=false) Long id, @RequestParam String title,
            @RequestParam int percent, @RequestParam LocalDateTime start, @RequestParam LocalDateTime end,
            @RequestParam(defaultValue="false") boolean flash, @RequestParam boolean category,
            @RequestParam(required=false) Set<Long> dishIds, @RequestParam(required=false) Set<Long> categoryIds,
            RedirectAttributes redirect) {
        try {
            service.save(id,title,percent,start,end,flash,category,category ? categoryIds : dishIds);
            redirect.addFlashAttribute("notice","Đã lưu đợt khuyến mãi.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("notice",ex.getMessage());
            if (id != null) redirect.addAttribute("edit",id);
        }
        return BACK;
    }

    @PostMapping("/{id}/toggle")
    public String toggle(@PathVariable long id, RedirectAttributes redirect) {
        try {
            service.toggle(id);
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("notice", ex.getMessage());
        }
        return BACK;
    }
}
