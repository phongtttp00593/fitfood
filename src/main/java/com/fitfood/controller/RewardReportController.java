package com.fitfood.controller;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class RewardReportController {
    public static final String PERSONAL = "/tai-khoan/diem/bao-cao";
    public static final String ADMIN = "/admin/points/report";
    private final AppUserRepository users;
    private final RewardReportService reports;

    public RewardReportController(AppUserRepository users, RewardReportService reports) {
        this.users = users;
        this.reports = reports;
    }

    public record Options(
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            RewardFilter.Kind kind,
            Long orderId,
            RewardFilter.Direction direction,
            Boolean oldest,
            Integer page,
            Boolean download) {

        RewardFilter filter() {
            return new RewardFilter(
                    from,
                    to,
                    kind,
                    orderId,
                    direction,
                    Boolean.TRUE.equals(oldest),
                    page == null ? 0 : page);
        }
    }

    private AppUser account(UserDetails principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return users.findByEmailIgnoreCase(principal.getUsername())
                .filter(AppUser::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    @GetMapping(PERSONAL)
    public String personal(
            @AuthenticationPrincipal UserDetails principal,
            @ModelAttribute Options options,
            Model model,
            HttpServletResponse response) throws IOException {
        if (principal == null) {
            return "redirect:/dang-nhap";
        }
        AppUser member = account(principal);
        return render(member.getId(), options, model, response);
    }

    @GetMapping(ADMIN)
    public String administration(
            @AuthenticationPrincipal UserDetails principal,
            @ModelAttribute Options options,
            Model model,
            HttpServletResponse response) throws IOException {
        if (!"ADMIN".equals(account(principal).getRole().name())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return render(null, options, model, response);
    }

    private String render(
            Long member,
            Options options,
            Model model,
            HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "private, no-store");
        RewardFilter filter;
        boolean valid = true;
        try {
            filter = options.filter();
        } catch (IllegalArgumentException invalid) {
            model.addAttribute("filterError", invalid.getMessage());
            filter = RewardFilter.all();
            valid = false;
        }
        if (valid && Boolean.TRUE.equals(options.download())) {
            response.setContentType("text/csv;charset=UTF-8");
            response.setHeader("Content-Disposition",
                    "attachment; filename=\"fitfood-diem.csv\"");
            reports.export(member, filter, response.getWriter());
            return null;
        }

        boolean admin = member == null;
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        model.addAttribute("today", today);
        model.addAttribute("week", today.minusDays(6));
        model.addAttribute("month", today.minusDays(29));
        model.addAttribute("year", today.withDayOfYear(1));
        model.addAttribute("adminReport", admin);
        model.addAttribute("route", admin ? ADMIN : PERSONAL);
        model.addAttribute("filter", filter);
        model.addAttribute("kinds", RewardFilter.Kind.values());
        model.addAttribute("directions", RewardFilter.Direction.values());
        if (valid) {
            model.addAttribute("report", reports.report(member, filter));
        }
        return "reward-report";
    }
}
