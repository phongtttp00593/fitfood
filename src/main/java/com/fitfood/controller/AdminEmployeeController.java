package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.UserRole;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.service.AccountService;
import com.fitfood.permission.PermissionService;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/employees")
@PreAuthorize("hasRole('ADMIN')")
public class AdminEmployeeController {
    private final AppUserRepository users;
    private final PermissionService permissions;
    private final PasswordEncoder passwords;
    private final JdbcTemplate jdbc;

    public AdminEmployeeController(AppUserRepository users, PermissionService permissions,
                                   PasswordEncoder passwords, JdbcTemplate jdbc) {
        this.users = users;
        this.permissions = permissions;
        this.passwords = passwords;
        this.jdbc = jdbc;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("employees", users.findByRoleAndEnabledTrueOrderByCreatedAtDesc(UserRole.EMPLOYEE));
        model.addAttribute("modules", permissions.employeeModules());
        model.addAttribute("selectedEmployeeId", null);
        return "admin-employees";
    }

    @GetMapping("/{id}/permissions")
    public String editPermissions(@PathVariable long id, Model model, RedirectAttributes flash) {
        AppUser employee = employeeOrNull(id);
        if (employee == null) {
            flash.addFlashAttribute("error", "Không tìm thấy tài khoản nhân viên.");
            return "redirect:/admin/employees";
        }
        model.addAttribute("employees", users.findByRoleAndEnabledTrueOrderByCreatedAtDesc(UserRole.EMPLOYEE));
        model.addAttribute("modules", permissions.employeeModules());
        model.addAttribute("selectedEmployeeId", id);
        model.addAttribute("selectedEmployee", employee);
        model.addAttribute("selectedCodes", permissions.assignedCodes(employee.getEmail()));
        return "admin-employees";
    }

    @PostMapping
    @Transactional
    public String create(@RequestParam String fullName, @RequestParam String email,
                         @RequestParam String password,
                         @RequestParam(name = "permissionCodes", required = false) List<String> codes,
                         RedirectAttributes flash) {
        String cleanName = fullName == null ? "" : fullName.trim();
        String cleanEmail = AccountService.normalizeEmail(email);
        if (cleanName.length() < 2 || cleanName.length() > 120) {
            flash.addFlashAttribute("error", "Họ tên phải có từ 2 đến 120 ký tự.");
            return "redirect:/admin/employees";
        }
        if (!AccountService.validEmail(cleanEmail)) {
            flash.addFlashAttribute("error", "Email không hợp lệ.");
            return "redirect:/admin/employees";
        }
        if (!AccountService.validPassword(password)) {
            flash.addFlashAttribute("error", "Mật khẩu phải có từ 8 đến 64 ký tự.");
            return "redirect:/admin/employees";
        }
        if (users.existsByEmailIgnoreCase(cleanEmail)) {
            flash.addFlashAttribute("error", "Email đã được sử dụng.");
            return "redirect:/admin/employees";
        }
        AppUser employee = new AppUser();
        employee.setFullName(cleanName);
        employee.setEmail(cleanEmail);
        employee.setPasswordHash(passwords.encode(password));
        employee.setRole(UserRole.EMPLOYEE);
        employee = users.saveAndFlush(employee);
        permissions.replaceEmployeePermissions(employee.getId(), codes);
        flash.addFlashAttribute("message", "Đã tạo tài khoản nhân viên và lưu quyền truy cập.");
        return "redirect:/admin/employees";
    }

    @PostMapping("/{id}/permissions")
    @Transactional
    public String updatePermissions(@PathVariable long id,
            @RequestParam(name = "permissionCodes", required = false) List<String> codes,
            RedirectAttributes flash) {
        AppUser employee = employeeOrNull(id);
        if (employee == null) {
            flash.addFlashAttribute("error", "Không tìm thấy tài khoản nhân viên.");
        } else {
            try {
                permissions.replaceEmployeePermissions(id, codes);
                flash.addFlashAttribute("message", "Đã cập nhật quyền cho " + employee.getFullName() + ".");
            } catch (IllegalArgumentException ex) {
                flash.addFlashAttribute("error", ex.getMessage());
            }
        }
        return "redirect:/admin/employees";
    }

    @PostMapping("/{id}/delete")
    @Transactional
    public String delete(@PathVariable long id, RedirectAttributes flash) {
        AppUser employee = employeeOrNull(id);
        if (employee == null) {
            flash.addFlashAttribute("error", "Không tìm thấy nhân viên đang hoạt động.");
            return "redirect:/admin/employees";
        }
        try {
            permissions.replaceEmployeePermissions(id, List.of());
            jdbc.update("DELETE FROM dbo.fitfood_password_reset_tokens WHERE user_id = ?", id);
            jdbc.update("UPDATE dbo.fitfood_orders SET assigned_staff_id = NULL WHERE assigned_staff_id = ?", id);
            jdbc.update("UPDATE dbo.fitfood_support_tickets SET assigned_staff_id = NULL WHERE assigned_staff_id = ?", id);
            jdbc.update("UPDATE dbo.fitfood_stock_movements SET changed_by_user_id = NULL WHERE changed_by_user_id = ?", id);
            users.delete(employee);
            users.flush();
            flash.addFlashAttribute("message", "Đã xóa vĩnh viễn tài khoản nhân viên khỏi hệ thống.");
            flash.addFlashAttribute("employeeDeleted", true);
        } catch (DataIntegrityViolationException ex) {
            flash.addFlashAttribute("error", "Không thể xóa vĩnh viễn vì nhân viên còn dữ liệu liên kết bắt buộc.");
        }
        return "redirect:/admin/employees";
    }

    private AppUser employeeOrNull(long id) {
        return users.findById(id)
                .filter(u -> u.getRole() == UserRole.EMPLOYEE && u.isEnabled())
                .orElse(null);
    }
}
