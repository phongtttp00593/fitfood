package com.fitfood.controller;

import java.util.UUID;

import com.fitfood.auth.repository.AppUserRepository;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/tai-khoan/voucher")
public class RewardVoucherController {
    private static final String WALLET = "redirect:/tai-khoan/voucher";
    private final AppUserRepository users;
    private final LoyaltyService loyalty;
    private final RewardVoucherService vouchers;

    public RewardVoucherController(
            AppUserRepository users,
            LoyaltyService loyalty,
            RewardVoucherService vouchers) {
        this.users = users;
        this.loyalty = loyalty;
        this.vouchers = vouchers;
    }

    private Long userId(UserDetails details) {
        if (details == null) {
            return null;
        }
        return users.findByEmailIgnoreCase(details.getUsername())
                .filter(user -> user.isEnabled())
                .map(user -> user.getId())
                .orElse(null);
    }

    // Mở kho voucher của khách đang đăng nhập.
    @GetMapping
    public String wallet(
            @AuthenticationPrincipal UserDetails details,
            @RequestParam(defaultValue = "0") int page,
            Model model) {
        Long id = userId(details);
        if (id == null) {
            return "redirect:/dang-nhap";
        }
        int current = Math.max(page, 0);
        var tier = loyalty.progress(id).current();
        long balance = loyalty.balance(id);
        // Lấy lịch sử theo trang và danh sách voucher còn dùng được.
        var archived = vouchers.archived(id, current);
        model.addAttribute("rank", tier);
        model.addAttribute("balance", balance);
        model.addAttribute("offers", RewardVoucher.catalogue(tier, balance));
        model.addAttribute("tickets", vouchers.available(id));
        model.addAttribute("archive", archived.stream().limit(10).toList());
        model.addAttribute("page", current);
        model.addAttribute("more", archived.size() > 10);
        return "member-vouchers";
    }

    // Bấm Đổi để gửi loại voucher và mã yêu cầu sang RewardVoucherService.exchange.
    @PostMapping("/doi")
    public String exchange(
            @AuthenticationPrincipal UserDetails details,
            @RequestParam RewardVoucher offer,
            @RequestParam UUID requestId,
            RedirectAttributes redirect) {
        Long id = userId(details);
        if (id == null) {
            return "redirect:/dang-nhap";
        }
        try {
            boolean created = vouchers.exchange(id, offer, requestId);
            redirect.addFlashAttribute("notice", created
                    ? "Đã thêm voucher vào ví. Bạn có thể chọn voucher khi thanh toán."
                    : "Yêu cầu này đã được xử lý. Số dư không bị trừ thêm.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("problem", ex.getMessage());
        }
        return WALLET;
    }

    // Bấm Trả để hoàn lại điểm của voucher chưa dùng.
    @PostMapping("/{id}/tra")
    public String giveBack(
            @AuthenticationPrincipal UserDetails details,
            @PathVariable long id,
            RedirectAttributes redirect) {
        Long owner = userId(details);
        if (owner == null) {
            return "redirect:/dang-nhap";
        }
        if (vouchers.giveBack(owner, id)) {
            redirect.addFlashAttribute("notice", "Đã trả voucher và hoàn điểm vào tài khoản.");
        } else {
            redirect.addFlashAttribute("problem", "Voucher này không còn khả dụng.");
        }
        return WALLET;
    }
}
