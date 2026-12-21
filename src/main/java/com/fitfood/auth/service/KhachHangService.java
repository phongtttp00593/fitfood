package com.fitfood.auth.service;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.CustomerProfile;
import com.fitfood.auth.model.UserRole;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.CustomerProfileRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class KhachHangService {
    private final AppUserRepository users;
    private final CustomerProfileRepository profiles;
    private final JdbcTemplate jdbc;

    public KhachHangService(AppUserRepository users, CustomerProfileRepository profiles, JdbcTemplate jdbc) {
        this.users = users;
        this.profiles = profiles;
        this.jdbc = jdbc;
    }

    // Tìm khách hàng theo từ khóa và trạng thái tài khoản.
    @Transactional(readOnly = true)
    public List<KhachHangAdminView> timKiemKhachHang(String keyword, String status) {
        String key = keyword == null ? "" : keyword.strip().toLowerCase(Locale.ROOT);
        String filter = status == null ? "all" : status;
        return users.findByRoleOrderByCreatedAtDesc(UserRole.USER).stream()
                .map(this::toView)
                .filter(customer -> key.isEmpty()
                        || contains(customer.getAccount().getFullName(), key)
                        || contains(customer.getAccount().getEmail(), key)
                        || contains(customer.getProfile() == null ? null : customer.getProfile().getPhone(), key)
                        || contains(customer.getProfile() == null ? null : customer.getProfile().getAddress(), key))
                .filter(customer -> switch (filter) {
                    case "active" -> customer.getAccount().isEnabled();
                    case "inactive" -> !customer.getAccount().isEnabled();
                    default -> true;
                }).toList();
    }

    // Đếm khách hàng theo trạng thái để hiển thị số liệu trên đầu trang.
    @Transactional(readOnly = true)
    public long demKhachHang(String status) {
        return users.findByRoleOrderByCreatedAtDesc(UserRole.USER).stream()
                .filter(user -> switch (status) {
                    case "active" -> user.isEnabled();
                    case "inactive" -> !user.isEnabled();
                    default -> true;
                }).count();
    }

    // Lấy thông tin của một khách hàng theo ID.
    @Transactional(readOnly = true)
    public KhachHangAdminView timKhachHang(Long id) {
        return toView(layTaiKhoanKhachHang(id));
    }

    // Lưu họ tên vào tài khoản và các thông tin liên hệ vào hồ sơ.
    @Transactional
    public void capNhatHoSo(Long id, String hoTen, String soDienThoai,
            String diaChi, LocalDate ngaySinh, String gioiTinh) {
        AppUser account = layTaiKhoanKhachHang(id);
        account.setFullName(hoTen.strip());
        users.save(account);

        // Nếu khách chưa có hồ sơ, tạo hồ sơ mới dùng cùng ID với tài khoản.
        CustomerProfile profile = profiles.findById(id).orElseGet(() -> {
            CustomerProfile created = new CustomerProfile();
            created.setUserId(id);
            return created;
        });
        profile.setPhone(blankToNull(soDienThoai));
        profile.setAddress(blankToNull(diaChi));
        profile.setBirthday(ngaySinh);
        profile.setGender(blankToNull(gioiTinh));
        profiles.save(profile);
    }

    // Đảo giá trị enabled để khóa tài khoản đang mở hoặc mở lại tài khoản đang khóa.
    @Transactional
    public boolean doiTrangThaiTaiKhoan(Long id) {
        AppUser account = layTaiKhoanKhachHang(id);
        account.setEnabled(!account.isEnabled());
        users.save(account);
        return account.isEnabled();
    }

    // Kiểm tra lịch sử đơn hàng trước khi xóa tài khoản.
    @Transactional
    public String xoaTaiKhoan(Long id) {
        AppUser account = layTaiKhoanKhachHang(id);
        Integer orderCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dbo.fitfood_orders WHERE user_id = ?",
                Integer.class, id);
        if (orderCount != null && orderCount > 0) {
            throw new IllegalStateException(
                    "Không thể xóa tài khoản vì khách hàng đã có " + orderCount
                            + " đơn hàng. Vui lòng khóa tài khoản thay thế.");
        }

        // Dọn dữ liệu liên quan của khách trước khi xóa tài khoản.
        jdbc.update(
                "DELETE ci FROM dbo.fitfood_cart_items ci INNER JOIN dbo.fitfood_carts c ON c.id = ci.cart_id WHERE c.user_id = ?",
                id);
        jdbc.update("DELETE FROM dbo.fitfood_carts WHERE user_id = ?", id);
        jdbc.update("DELETE FROM dbo.fitfood_password_reset_tokens WHERE user_id = ?", id);
        jdbc.update(
                "DELETE m FROM dbo.fitfood_support_messages m INNER JOIN dbo.fitfood_support_tickets t ON t.id = m.ticket_id WHERE t.user_id = ?",
                id);
        jdbc.update("DELETE FROM dbo.fitfood_support_messages WHERE sender_user_id = ?", id);
        jdbc.update("DELETE FROM dbo.fitfood_support_tickets WHERE user_id = ?", id);
        jdbc.update(
                "IF OBJECT_ID('dbo.fitfood_customer_meal_plans', 'U') IS NOT NULL DELETE FROM dbo.fitfood_customer_meal_plans WHERE user_id = ?",
                id);
        jdbc.update("DELETE FROM dbo.fitfood_employee_permissions WHERE user_id = ?", id);
        jdbc.update("DELETE FROM dbo.fitfood_customer_profiles WHERE user_id = ?", id);

        String displayName = account.getFullName() != null && !account.getFullName().isBlank()
                ? account.getFullName()
                : account.getEmail();
        users.delete(account);
        return displayName;
    }

    private KhachHangAdminView toView(AppUser account) {
        return new KhachHangAdminView(account, profiles.findById(account.getId()).orElse(null));
    }

    private AppUser layTaiKhoanKhachHang(Long id) {
        AppUser account = users.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (account.getRole() != UserRole.USER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return account;
    }

    private static boolean contains(String value, String keyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(keyword);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
