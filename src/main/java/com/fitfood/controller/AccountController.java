package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.CustomerProfile;
import com.fitfood.auth.model.UserRole;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.CustomerProfileRepository;
import com.fitfood.auth.service.PasswordChangeService;
import com.fitfood.meal.CustomerMealPlan;
import com.fitfood.meal.CustomerMealPlanRepository;
import com.fitfood.meal.MealPlanRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AccountController {
    private final AppUserRepository users;
    private final MealPlanRepository mealPlans;
    private final CustomerMealPlanRepository customerMealPlans;
    private final JdbcTemplate jdbc;
    private final CustomerProfileRepository profiles;
    private final PasswordChangeService passwordChangeService;

    public AccountController(AppUserRepository users, MealPlanRepository mealPlans,
            CustomerMealPlanRepository customerMealPlans, JdbcTemplate jdbc, CustomerProfileRepository profiles,
            PasswordChangeService passwordChangeService) {
        this.users = users;
        this.mealPlans = mealPlans;
        this.customerMealPlans = customerMealPlans;
        this.jdbc = jdbc;
        this.profiles = profiles;
        this.passwordChangeService = passwordChangeService;
    }

    @GetMapping("/tai-khoan")
    public String myAccount(Authentication authentication, Model model) {
        AppUser user = users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();
        CustomerProfile profile = user.getRole() == UserRole.USER
                ? profiles.findById(user.getId()).orElse(null) : null;
        model.addAttribute("accountPhone", profile == null ? null : profile.getPhone());
        model.addAttribute("accountAddress", profile == null ? null : profile.getAddress());
        if (!model.containsAttribute("editFullName")) model.addAttribute("editFullName", user.getFullName());
        if (!model.containsAttribute("editPhone")) model.addAttribute("editPhone", profile == null ? "" : profile.getPhone());
        if (!model.containsAttribute("editAddress")) model.addAttribute("editAddress", profile == null ? "" : profile.getAddress());
        return "account";
    }

    @PostMapping("/tai-khoan/doi-mat-khau")
    public String changePassword(Authentication authentication,
            @RequestParam(defaultValue = "") String currentPassword,
            @RequestParam(defaultValue = "") String newPassword,
            @RequestParam(defaultValue = "") String confirmPassword,
            RedirectAttributes redirect) {
        try {
            passwordChangeService.changePassword(authentication.getName(), currentPassword, newPassword, confirmPassword);
            redirect.addFlashAttribute("passwordSuccess", "Đổi mật khẩu thành công.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("passwordError", ex.getMessage());
        }
        return "redirect:/tai-khoan#doi-mat-khau";
    }

    @PostMapping("/tai-khoan/cap-nhat")
    @Transactional
    public String updateAccount(Authentication authentication,
            @RequestParam(defaultValue = "") String fullName,
            @RequestParam(defaultValue = "") String phone,
            @RequestParam(defaultValue = "") String address,
            RedirectAttributes redirect) {
        AppUser user = users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();
        String name = fullName.strip();
        String cleanPhone = phone.strip();
        String cleanAddress = address.strip();
        String error = null;
        if (name.length() < 2 || name.length() > 120) {
            error = "Họ tên phải có từ 2 đến 120 ký tự.";
        } else if (user.getRole() == UserRole.USER && !cleanPhone.isEmpty() && !cleanPhone.matches("[0-9]{10}")) {
            error = "Số điện thoại phải gồm đúng 10 chữ số.";
        } else if (user.getRole() == UserRole.USER && cleanAddress.length() > 255) {
            error = "Địa chỉ không được quá 255 ký tự.";
        }
        if (error != null) {
            redirect.addFlashAttribute("accountError", error);
            redirect.addFlashAttribute("editFullName", fullName);
            redirect.addFlashAttribute("editPhone", phone);
            redirect.addFlashAttribute("editAddress", address);
            return "redirect:/tai-khoan#chinh-sua";
        }
        user.setFullName(name);
        users.save(user);
        if (user.getRole() == UserRole.USER) {
            CustomerProfile profile = profiles.findById(user.getId()).orElseGet(() -> {
                CustomerProfile created = new CustomerProfile();
                created.setUserId(user.getId());
                return created;
            });
            profile.setPhone(cleanPhone.isEmpty() ? null : cleanPhone);
            profile.setAddress(cleanAddress.isEmpty() ? null : cleanAddress);
            profiles.save(profile);
        }
        redirect.addFlashAttribute("accountSuccess", "Thông tin tài khoản đã được cập nhật.");
        return "redirect:/tai-khoan";
    }

    @PostMapping("/tai-khoan/goi-an")
    @PreAuthorize("hasRole('USER')")
    public String chooseMealPlan(Authentication authentication,
            @RequestParam Long mealPlanId, RedirectAttributes redirect) {
        AppUser customer = users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();
        var plan = mealPlans.findByIdAndActiveTrue(mealPlanId);
        if (plan.isEmpty()) {
            redirect.addFlashAttribute("mealPlanError", "Gói ăn không còn khả dụng. Bạn hãy chọn gói khác.");
            return "redirect:/menu?category=goi-an#menuApp";
        }
        customerMealPlans.save(new CustomerMealPlan(customer.getId(), plan.get().getId()));
        redirect.addFlashAttribute("mealPlanSuccess", "Bạn đã chọn gói “" + plan.get().getName() + "”.");
        return "redirect:/menu?category=goi-an#menuApp";
    }
    @PostMapping("/tai-khoan/goi-an/mon")
    @PreAuthorize("hasRole('USER')")
    @Transactional
    public String changeMealInPlan(Authentication authentication,
            @RequestParam Long mealPlanId,
            @RequestParam Long slotProductId,
            @RequestParam Long productId,
            RedirectAttributes redirect) {
        AppUser customer = users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();
        Integer selectedPlan = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_customer_meal_plans
                WHERE user_id = ? AND meal_plan_id = ?
                """, Integer.class, customer.getId(), mealPlanId);
        Integer validSlot = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_meal_plan_items
                WHERE meal_plan_id = ? AND product_id = ?
                """, Integer.class, mealPlanId, slotProductId);
        Integer activeProduct = jdbc.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_products WHERE id = ? AND active = 1
                """, Integer.class, productId);
        if (selectedPlan == null || selectedPlan == 0 || validSlot == null || validSlot == 0
                || activeProduct == null || activeProduct == 0) {
            redirect.addFlashAttribute("mealPlanError", "Không thể đổi món. Hãy kiểm tra gói ăn và món đã chọn.");
            return "redirect:/menu?category=goi-an#menuApp";
        }

        int updated = jdbc.update("""
                UPDATE dbo.fitfood_customer_meal_plan_items
                SET product_id = ?
                WHERE user_id = ? AND meal_plan_id = ? AND slot_product_id = ?
                """, productId, customer.getId(), mealPlanId, slotProductId);
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO dbo.fitfood_customer_meal_plan_items
                        (user_id, meal_plan_id, slot_product_id, product_id)
                    VALUES (?, ?, ?, ?)
                    """, customer.getId(), mealPlanId, slotProductId, productId);
        }
        redirect.addFlashAttribute("mealPlanSuccess", "Đã cập nhật món ăn trong gói của bạn.");
        return "redirect:/menu?category=goi-an#menuApp";
    }
}
