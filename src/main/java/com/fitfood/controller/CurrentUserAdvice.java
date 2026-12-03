package com.fitfood.controller;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.UserRole;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.permission.PermissionService;
import java.util.Set;
import java.util.stream.Collectors;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class CurrentUserAdvice {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter
            .ofPattern("dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final AppUserRepository users;
    private final PermissionService permissions;
    private final JdbcTemplate jdbc;

    public CurrentUserAdvice(AppUserRepository users, PermissionService permissions, JdbcTemplate jdbc) {
        this.users = users;
        this.permissions = permissions;
        this.jdbc = jdbc;
    }

    private boolean loggedIn(Authentication auth) {
        return auth != null && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken);
    }

    @ModelAttribute("currentUserEmail")
    public String currentUserEmail(Authentication auth) {
        return loggedIn(auth) ? auth.getName() : null;
    }

    @ModelAttribute("isAdmin")
    public boolean isAdmin(Authentication auth) {
        return loggedIn(auth) && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    @ModelAttribute("isEmployee")
    public boolean isEmployee(Authentication auth) {
        return loggedIn(auth) && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_EMPLOYEE"));
    }

    @ModelAttribute("isCustomer")
    public boolean isCustomer(Authentication auth) {
        return loggedIn(auth) && !isAdmin(auth) && !isEmployee(auth);
    }

    @ModelAttribute("currentPermissionCodes")
    public Set<String> currentPermissionCodes(Authentication auth) {
        if (!loggedIn(auth)) return Set.of();
        if (isAdmin(auth)) return permissions.employeeModules().stream()
                .map(PermissionService.Module::code).collect(Collectors.toSet());
        return isEmployee(auth) ? permissions.assignedCodes(auth.getName()) : Set.of();
    }

    @ModelAttribute("accountInfo")
    public AccountInfo accountInfo(Authentication auth) {
        if (!loggedIn(auth)) return null;
        return users.findByEmailIgnoreCase(auth.getName())
                .map(this::toAccountInfo).orElse(null);
    }

    @ModelAttribute("cartCount")
    public int cartCount(Authentication auth) {
        if (!isCustomer(auth)) return 0;
        try {
            Integer total = jdbc.queryForObject("""
                SELECT COALESCE(SUM(ci.quantity), 0)
                FROM dbo.fitfood_carts c
                JOIN dbo.fitfood_cart_items ci ON ci.cart_id = c.id
                JOIN dbo.fitfood_users u ON u.id = c.user_id
                WHERE UPPER(u.email) = UPPER(?) AND ci.quantity > 0
                """, Integer.class, auth.getName());
            return total == null ? 0 : Math.max(0, total);
        } catch (Exception e) {
            return 0;
        }
    }

    private AccountInfo toAccountInfo(AppUser user) {
        String name = user.getFullName();
        String initial = name.isBlank() ? "F" : name.substring(0, 1).toUpperCase();
        String role = switch (user.getRole()) {
            case ADMIN -> "Quản trị viên";
            case EMPLOYEE -> "Nhân viên";
            case USER -> "Khách hàng";
        };
        String since = user.getCreatedAt() == null ? "Chưa có" : DATE_FORMAT.format(user.getCreatedAt());
        return new AccountInfo(name, user.getEmail(), role, initial, since);
    }

    public static class AccountInfo {
        private final String fullName, email, role, initials, joinedDate;

        public AccountInfo(String fullName, String email, String role, String initials, String joinedDate) {
            this.fullName = fullName;
            this.email = email;
            this.role = role;
            this.initials = initials;
            this.joinedDate = joinedDate;
        }
        public String getFullName() { return fullName; }
        public String getEmail() { return email; }
        public String getRole() { return role; }
        public String getInitials() { return initials; }
        public String getJoinedDate() { return joinedDate; }
    }
}
