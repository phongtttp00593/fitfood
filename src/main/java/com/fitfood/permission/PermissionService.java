package com.fitfood.permission;

import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * Kiểm tra quyền dựa trên VaiTro - Quyen - PhanQuyen của SQL Server.
 * Role Java ADMIN ứng với MaVaiTroCode QUAN_TRI (không phụ thuộc MaVaiTro = 2).
 * Nếu bảng quyền chưa được tạo / SQL gặp lỗi: từ chối, KHÔNG tự cho qua.
 */
@Service("permissionService")
public class PermissionService {
    private static final Logger log = LoggerFactory.getLogger(PermissionService.class);
    private static final String ADMIN_SQL_ROLE = "QUAN_TRI";

    private final JdbcTemplate jdbc;
    private static final List<Module> EMPLOYEE_MODULES = List.of(
        new Module("XEM_TONG_QUAN", "Tổng quan (Dashboard)", "/admin"),
        new Module("QUAN_LY_DANH_MUC", "Danh mục", "/admin/categories"),
        new Module("QUAN_LY_SAN_PHAM", "Sản phẩm và biến thể món ăn", "/admin/products"),
        new Module("QUAN_LY_KHUYEN_MAI", "Khuyến mãi", "/admin/promotions"),
        new Module("QUAN_LY_KHACH_HANG", "Khách hàng", "/admin/customers"),
        new Module("QUAN_LY_DON_HANG", "Đơn hàng và hóa đơn", "/admin/orders"),
        new Module("QUAN_LY_GIAO_HANG", "Giao hàng", "/admin/deliveries"),
        new Module("HO_TRO_KHACH_HANG", "Hỗ trợ khách hàng", "/admin/support"),
        new Module("XEM_BAO_CAO", "Thống kê và báo cáo", "/admin/reports")
    );

    public PermissionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean allowed(Authentication authentication, String permissionCode) {
        if (authentication == null || !authentication.isAuthenticated()
                || permissionCode == null || permissionCode.isBlank()) {
            return false;
        }
        try {
            if (hasRole(authentication, "ROLE_EMPLOYEE")) {
                Integer assigned = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM dbo.fitfood_employee_permissions ep
                    JOIN dbo.Quyen q ON q.MaQuyen = ep.permission_id
                    JOIN dbo.fitfood_users u ON u.id = ep.user_id
                    WHERE u.email = ? AND q.MaQuyenCode = ?
                    """, Integer.class, authentication.getName(), permissionCode);
                return assigned != null && assigned > 0 && isEmployeeModule(permissionCode);
            }
            if (!hasRole(authentication, "ROLE_ADMIN")) return false;
            Integer n = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM dbo.PhanQuyen AS pq
                JOIN dbo.VaiTro AS vt ON vt.MaVaiTro = pq.MaVaiTro
                JOIN dbo.Quyen AS q ON q.MaQuyen = pq.MaQuyen
                WHERE vt.MaVaiTroCode = ? AND q.MaQuyenCode = ?
                """, Integer.class, ADMIN_SQL_ROLE, permissionCode);
            return n != null && n > 0;
        } catch (DataAccessException ex) {
            log.warn("Khong the kiem tra quyen SQL ({}): {}", permissionCode, ex.getMessage());
            return false;
        }
    }

    private boolean hasRole(Authentication auth, String role) {
        return auth.getAuthorities().stream().anyMatch(a -> role.equals(a.getAuthority()));
    }

    public List<Module> employeeModules() { return EMPLOYEE_MODULES; }

    public List<Module> assignedEmployeeModules(String email) {
        Set<String> assigned = assignedCodes(email);
        return EMPLOYEE_MODULES.stream().filter(m -> assigned.contains(m.code())).toList();
    }

    public Set<String> assignedCodes(String email) {
        try {
            return new LinkedHashSet<>(jdbc.queryForList("""
                SELECT q.MaQuyenCode FROM dbo.fitfood_employee_permissions ep
                JOIN dbo.Quyen q ON q.MaQuyen = ep.permission_id
                JOIN dbo.fitfood_users u ON u.id = ep.user_id
                WHERE u.email = ?
                """, String.class, email));
        } catch (DataAccessException ex) {
            log.warn("Khong the doc quyen nhan vien: {}", ex.getMessage());
            return Set.of();
        }
    }

    public void replaceEmployeePermissions(long userId, List<String> requestedCodes) {
        Set<String> valid = new LinkedHashSet<>();
        if (requestedCodes != null) {
            for (String code : requestedCodes) {
                if (!isEmployeeModule(code)) throw new IllegalArgumentException("Chức năng được chọn không hợp lệ.");
                valid.add(code);
            }
        }
        jdbc.update("DELETE FROM dbo.fitfood_employee_permissions WHERE user_id = ?", userId);
        for (String code : valid) {
            jdbc.update("""
                INSERT INTO dbo.fitfood_employee_permissions(user_id, permission_id)
                SELECT ?, MaQuyen FROM dbo.Quyen WHERE MaQuyenCode = ?
                """, userId, code);
        }
    }

    private boolean isEmployeeModule(String code) {
        return EMPLOYEE_MODULES.stream().anyMatch(m -> m.code().equals(code));
    }

    public record Module(String code, String name, String url) { }

    public List<PermissionView> adminPermissions() {
        try {
            return jdbc.query("""
                SELECT q.MaQuyenCode, q.TenQuyen
                FROM dbo.PhanQuyen AS pq
                JOIN dbo.VaiTro AS vt ON vt.MaVaiTro = pq.MaVaiTro
                JOIN dbo.Quyen AS q ON q.MaQuyen = pq.MaQuyen
                WHERE vt.MaVaiTroCode = ?
                ORDER BY q.MaQuyen
                """, (rs, rowNum) -> {
                    String code = rs.getString("MaQuyenCode");
                    String status = switch (code) {
                        case "DANG_NHAP", "QUEN_MAT_KHAU", "QUAN_LY_DANH_MUC", "QUAN_LY_KHACH_HANG",
                             "DAT_HANG", "XEM_LICH_SU_DON_HANG", "THEO_DOI_DON_HANG", "HUY_DON_HANG",
                             "QUAN_LY_DON_HANG", "QUAN_LY_GIAO_HANG" -> "Đã hoạt động";
                        case "XEM_THUC_DON", "XEM_DANH_MUC", "XEM_CHI_TIET_SAN_PHAM",
                             "TIM_KIEM_SAN_PHAM", "QUAN_LY_SAN_PHAM", "XEM_BAO_CAO" -> "Giao diện mẫu";
                        default -> "Chưa triển khai";
                    };
                    String css = switch (status) {
                        case "Đã hoạt động" -> "perm-live";
                        case "Giao diện mẫu" -> "perm-demo";
                        default -> "perm-pending";
                    };
                    return new PermissionView(code, rs.getString("TenQuyen"), status, css);
                }, ADMIN_SQL_ROLE);
        } catch (DataAccessException ex) {
            log.warn("Chua doc duoc bang phan quyen FITFOOD: {}", ex.getMessage());
            return List.of();
        }
    }

    public static class PermissionView {
        private final String code;
        private final String name;
        private final String status;
        private final String statusClass;

        public PermissionView(String code, String name, String status, String statusClass) {
            this.code = code;
            this.name = name;
            this.status = status;
            this.statusClass = statusClass;
        }
        public String getCode() { return code; }
        public String getName() { return name; }
        public String getStatus() { return status; }
        public String getStatusClass() { return statusClass; }
    }
}
