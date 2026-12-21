package com.fitfood.controller;

import java.security.Principal;
import java.util.UUID;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/points")
public class RewardAdminController {
    private final RewardAdminService service;
    private final LoyaltyService loyalty;

    public RewardAdminController(RewardAdminService service, LoyaltyService loyalty) {
        this.service = service;
        this.loyalty = loyalty;
    }

    // Mở trang quản lý điểm và lọc danh sách thành viên.
    @GetMapping
    public String index(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) RewardTier tier,
            @RequestParam(defaultValue = "balance") String sort,
            @RequestParam(defaultValue = "0") int page,
            Model model) {
        var search = new RewardAdminService.Search(q, tier, page, sort);
        var members = service.members(search);
        model.addAttribute("search", search);
        model.addAttribute("tiers", RewardTier.values());
        model.addAttribute("totals", service.totals());
        model.addAttribute("members", members.stream()
                .limit(RewardAdminService.PAGE_SIZE)
                .toList());
        model.addAttribute("more", members.size() > RewardAdminService.PAGE_SIZE);
        return "admin-points";
    }

    // Xem số dư, các giao dịch gần đây và lịch sử điều chỉnh của một thành viên.
    @GetMapping("/{id}")
    public String detail(
            @PathVariable long id,
            @RequestParam(defaultValue = "0") int page,
            Model model,
            RedirectAttributes redirect) {
        try {
            model.addAttribute("member", service.member(id));
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
            return "redirect:/admin/points";
        }
        int current = Math.max(0, page);
        var audit = service.audit(id, current);
        model.addAttribute("requestId", UUID.randomUUID());
        model.addAttribute("events", loyalty.history(id, 0).stream().limit(10).toList());
        model.addAttribute("changes", audit.stream().limit(RewardAdminService.PAGE_SIZE).toList());
        model.addAttribute("page", current);
        model.addAttribute("more", audit.size() > RewardAdminService.PAGE_SIZE);
        return "admin-points-detail";
    }

    // Nhận số điểm cộng hoặc trừ và lý do admin nhập.
    @PostMapping("/{id}/adjust")
    public String adjust(
            @PathVariable long id,
            @RequestParam long amount,
            @RequestParam String reason,
            @RequestParam UUID requestId,
            @RequestParam long expected,
            Principal principal,
            RedirectAttributes redirect) {
        try {
            var change = new RewardAdminService.Adjustment(amount, reason, requestId, expected);
            boolean applied = service.adjust(principal.getName(), id, change);
            redirect.addFlashAttribute("notice", applied
                    ? "Đã cập nhật số dư và ghi nhật ký."
                    : "Yêu cầu đã được xử lý trước đó.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
        }
        return "redirect:/admin/points/" + id;
    }
}
