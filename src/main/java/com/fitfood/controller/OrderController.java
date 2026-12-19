package com.fitfood.controller;

import java.util.Map;
import java.util.LinkedHashMap;
import org.springframework.jdbc.core.RowMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Trang quản trị "Đơn hàng" (/admin/orders).
 * Controller này chỉ đọc/ghi trực tiếp bằng JdbcTemplate (SQL thuần), KHÔNG
 * dùng JPA/Entity,
 * vì đơn hàng cần JOIN nhiều bảng và lọc/tìm kiếm linh hoạt theo yêu cầu quản
 * trị.
 *
 * Quyền truy cập: chỉ tài khoản có quyền SQL "QUAN_LY_DON_HANG" mới gọi được
 * bất kỳ
 * method nào trong class này (được Spring Security kiểm tra qua @PreAuthorize ở
 * cấp class,
 * dựa vào PermissionService).
 */
@Controller
@RequestMapping("/admin/orders")
@PreAuthorize("@permissionService.allowed(authentication, 'QUAN_LY_DON_HANG')")
public class OrderController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.promotion.PromotionUsageService promotionUsage;
    @org.springframework.beans.factory.annotation.Autowired
    private com.fitfood.combo.ComboService combos;
    @org.springframework.beans.factory.annotation.Autowired
    private ToppingStock toppingStock;

    // Danh sách trạng thái hợp lệ của 1 đơn hàng, dùng để:
    // 1) đổ vào <select> trên giao diện (model "orderStatuses")
    // 2) validate giá trị status gửi lên từ form (VALID_STATUSES)
    private static final List<String> ORDER_STATUSES = List.of(
            "Chờ xác nhận", "Đang xử lý", "Đang giao", "Hoàn thành", "Đã hủy");
    // Set để kiểm tra "status có hợp lệ không" nhanh hơn List (O(1) thay vì O(n))
    private static final Set<String> VALID_STATUSES = Set.copyOf(ORDER_STATUSES);

    private boolean canUpdateStatus(String currentStatus, String newStatus) {

        if (currentStatus == null || newStatus == null) {
            return false;
        }

        return switch (currentStatus) {

            case "Chờ xác nhận" ->
                "Đang xử lý".equals(newStatus)
                        || "Đã hủy".equals(newStatus);

            case "Đang xử lý" ->
                "Đang giao".equals(newStatus)
                        || "Đã hủy".equals(newStatus);

            case "Đang giao" ->
                "Hoàn thành".equals(newStatus)
                        || "Đã hủy".equals(newStatus);

            case "Hoàn thành", "Đã hủy" ->
                false;

            default -> false;
        };
    }

    // Chỉ đơn ở các trạng thái này mới được xóa (xem method delete()).
    private static final Set<String> DELETABLE_STATUSES = Set.of("Chờ xác nhận", "Đã hủy", "Hoàn thành");

    // Gom các chuỗi lặp lại nhiều lần thành hằng số (giống DeliveryController).
    private static final String FLASH_ERROR = "error";
    private static final String FLASH_SUCCESS = "success";
    private static final String PARAM_KEYWORD = "keyword";
    private static final String PARAM_FILTER = "filter";
    private static final String REDIRECT_ORDERS = "redirect:/admin/orders";

    // JdbcTemplate: lớp tiện ích của Spring để chạy SQL thuần (SELECT/UPDATE...)
    // mà không cần tự quản lý Connection, PreparedStatement, đóng/mở kết nối.
    private final JdbcTemplate jdbc;

    // Spring tự động "tiêm" (dependency injection) JdbcTemplate đã cấu hình sẵn
    // (kết nối tới SQL Server, xem application.properties) vào constructor này.
    public OrderController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * GET /admin/orders?keyword=...&filter=...
     * Hiển thị danh sách đơn hàng, có thể lọc theo trạng thái (filter)
     * và/hoặc tìm theo từ khóa (keyword: tên khách, email, hoặc mã đơn).
     */
    @GetMapping
    public String list(@RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "all") String filter,
            @RequestParam(defaultValue = "1") int page,
            Authentication authentication,
            Model model) {
        boolean employee = isEmployee(authentication);
        Long employeeId = employee ? userId(authentication) : null;
        // Bỏ khoảng trắng dư ở đầu/cuối từ khóa tìm kiếm
        String normalizedKeyword = keyword.strip();
        // Nếu filter không nằm trong danh sách trạng thái hợp lệ -> coi như "all"
        // (không lọc)
        // Tránh trường hợp người dùng sửa query string tay (?filter=abc) gây lỗi SQL
        // hoặc lọt dữ liệu.
        String normalizedFilter = VALID_STATUSES.contains(filter) ? filter : "all";

        // Danh sách tham số sẽ truyền vào PreparedStatement theo đúng thứ tự dấu "?"
        // xuất hiện trong câu SQL được build động ở dưới.
        List<Object> parameters = new ArrayList<>();

        // Câu SQL cơ bản: lấy đơn hàng + tên/email khách hàng (JOIN users)
        // + đếm số dòng sản phẩm trong đơn (LEFT JOIN order_items rồi COUNT).
        // "WHERE 1 = 1" là mẹo thường dùng để các đoạn "AND ..." phía dưới
        // có thể nối vào tự do mà không cần tự xử lý trường hợp "WHERE đầu tiên hay là
        // AND".
        StringBuilder sql = new StringBuilder(
                """
                        SELECT o.id, o.placed_at, u.full_name, u.email,
                               COALESCE(d.receiver_phone, cp.phone) AS phone,
                               COALESCE(d.delivery_address, cp.address) AS address,
                               o.status, o.total,
                               COALESCE((
                                   SELECT TOP 1 pm.status
                                   FROM dbo.fitfood_payments pm
                                   WHERE pm.order_id = o.id
                                   ORDER BY pm.id DESC
                               ), N'Chưa thanh toán') AS payment_status,
                               (
                                SELECT TOP 1 pm.payment_method
                                 FROM dbo.fitfood_payments pm
                                 WHERE pm.order_id = o.id
                                ORDER BY pm.id DESC
                                ) AS payment_method,
                               COUNT(oi.id) AS item_count,
                               o.assigned_staff_id,
                               (SELECT staff.full_name FROM dbo.fitfood_users staff WHERE staff.id = o.assigned_staff_id) AS assigned_staff_name,
                               COALESCE(o.admin_hidden, 0) AS admin_hidden
                        FROM dbo.fitfood_orders AS o
                        JOIN dbo.fitfood_users AS u ON u.id = o.user_id
                        LEFT JOIN dbo.fitfood_deliveries AS d ON d.order_id = o.id
                        LEFT JOIN dbo.fitfood_customer_profiles AS cp ON cp.user_id = u.id
                        LEFT JOIN dbo.fitfood_order_items AS oi ON oi.order_id = o.id
                        WHERE 1 = 1
                        """);

        if (employee) {
            sql.append(" AND o.assigned_staff_id = ?");
            parameters.add(employeeId);
        }

        // Đơn VNPAY chưa thanh toán thì chưa đưa vào danh sách xử lý
        sql.append("""
             AND NOT EXISTS (
                 SELECT 1
                 FROM dbo.fitfood_payments p_unpaid
                 WHERE p_unpaid.order_id = o.id
                   AND p_unpaid.payment_method = N'VNPAY'
                   AND p_unpaid.status <> N'Đã thanh toán'
                   AND NOT EXISTS (
                       SELECT 1
                       FROM dbo.fitfood_payments p_paid
                       WHERE p_paid.order_id = o.id
                         AND p_paid.status = N'Đã thanh toán'
                   )
             )
            """);

        // Nếu có lọc theo trạng thái cụ thể (khác "all") thì thêm điều kiện AND
        // o.status = ?
        if (!"all".equals(normalizedFilter)) {
            sql.append(" AND o.status = ?");
            parameters.add(normalizedFilter);
        }
        // Nếu có từ khóa tìm kiếm thì thêm điều kiện OR giữa 3 cột: tên, email, mã đơn.
        // Dùng "?" (PreparedStatement) để Spring tự escape giá trị -> chống SQL
        // Injection.
        if (!normalizedKeyword.isEmpty()) {
            sql.append("""
                     AND (u.full_name LIKE ? OR u.email LIKE ?
                          OR d.receiver_phone LIKE ? OR cp.phone LIKE ?
                          OR d.delivery_address LIKE ? OR cp.address LIKE ?
                          OR CONVERT(VARCHAR(20), o.id) LIKE ?)
                    """);
            // "%keyword%" để LIKE tìm khớp ở bất kỳ vị trí nào trong chuỗi
            String search = "%" + normalizedKeyword + "%";
            parameters.add(search);
            parameters.add(search);
            parameters.add(search);
            parameters.add(search);
            parameters.add(search);
            parameters.add(search);
            parameters.add(search);
        }
        // GROUP BY vì có COUNT(oi.id); ORDER BY đơn mới nhất lên trước.
        sql.append("""
                 GROUP BY o.id, o.placed_at, u.full_name, u.email,
                          d.receiver_phone, cp.phone, d.delivery_address, cp.address,
                          o.status, o.total, o.assigned_staff_id, o.admin_hidden
                 ORDER BY COALESCE(o.admin_hidden, 0) ASC,
                          CASE o.status
                              WHEN N'Chờ xác nhận' THEN 0
                              WHEN N'Đang xử lý' THEN 1
                              WHEN N'Đang giao' THEN 2
                              WHEN N'Hoàn thành' THEN 3
                              ELSE 4
                          END ASC,
                          CASE WHEN o.status IN (N'Đang xử lý', N'Đang giao') THEN o.placed_at END ASC,
                          CASE WHEN o.status IN (N'Đang xử lý', N'Đang giao') THEN o.id END ASC,
                          o.placed_at DESC,
                          o.id DESC
                """);

        // Thực thi câu SQL đã build, với tham số theo đúng thứ tự trong "parameters".
        // Lambda (rs, rowNum) -> ... là RowMapper: với MỖI dòng kết quả trả về từ SQL
        // Server,
        // Spring sẽ gọi lambda này 1 lần để "map" dòng đó (ResultSet) thành 1 object
        // Java (OrderRow).
        List<OrderRow> orders = jdbc.query(sql.toString(), (rs, rowNum) -> {
            // Timestamp (kiểu JDBC) -> LocalDateTime (kiểu Java hiện đại, dễ dùng ở
            // Thymeleaf)
            Timestamp placedAt = rs.getTimestamp("placed_at");
            return new OrderRow(
                    rs.getLong("id"),
                    placedAt == null ? null : placedAt.toLocalDateTime(),
                    rs.getString("full_name"),
                    rs.getString("email"),
                    rs.getString("phone"),
                    rs.getString("address"),
                    rs.getString("status"),
                    rs.getString("payment_status"),
                    rs.getString("payment_method"),
                    rs.getBigDecimal("total"),
                    rs.getInt("item_count"),
                    (Long) rs.getObject("assigned_staff_id"),
                    rs.getString("assigned_staff_name"),
                    rs.getBoolean("admin_hidden"));
        }, parameters.toArray());

        // Đưa dữ liệu vào Model để template Thymeleaf (admin-orders.html) đọc và render
        // ra HTML.
        // Số đơn hàng trên mỗi trang
        int pageSize = 10;

        // Tổng số đơn hàng sau khi tìm kiếm và lọc
        int totalOrders = orders.size();

        // Tính tổng số trang
        int totalPages = Math.max(
                1,
                (int) Math.ceil((double) totalOrders / pageSize));

        // Đảm bảo số trang hợp lệ
        page = Math.max(1, Math.min(page, totalPages));

        // Xác định vị trí bắt đầu và kết thúc
        int start = (page - 1) * pageSize;

        int end = Math.min(start + pageSize, totalOrders);

        // Lấy danh sách đơn hàng của trang hiện tại
        List<OrderRow> paginatedOrders = orders.subList(start, end);

        // Truyền dữ liệu sang giao diện
        model.addAttribute("orders", paginatedOrders);
        model.addAttribute("currentPage", page);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("totalOrders", totalOrders);
        model.addAttribute("pageSize", pageSize);
        model.addAttribute(PARAM_KEYWORD, normalizedKeyword);
        model.addAttribute(PARAM_FILTER, normalizedFilter);
        model.addAttribute("orderStatuses", ORDER_STATUSES);
        model.addAttribute("employeeView", employee);
        model.addAttribute("employees", employee ? List.of() : jdbc.queryForList("""
                SELECT id, full_name FROM dbo.fitfood_users
                WHERE role = N'EMPLOYEE' AND enabled = 1
                ORDER BY full_name
                """));
        return "admin-orders"; // tên file template (templates/admin-orders.html)
    }

    /**
     * POST /admin/orders/{id}/status
     * Cập nhật trạng thái của 1 đơn hàng (id lấy từ URL), rồi quay lại trang danh
     * sách,
     * vẫn giữ nguyên bộ lọc/từ khóa đang xem (keyword, filter) để không bị mất vị
     * trí tìm kiếm.
     */

    @GetMapping("/{id}")
    public String detail(@PathVariable long id, Authentication authentication, Model model) {
        boolean employee = isEmployee(authentication);
        Long employeeId = employee ? userId(authentication) : null;

        String sql = """
                SELECT o.id, o.placed_at, u.full_name, u.email,
                       COALESCE(d.receiver_phone, cp.phone) AS phone,
                       COALESCE(d.delivery_address, cp.address) AS address,
                       o.status, o.note,
                       o.subtotal, o.discount, o.delivery_fee, o.total,
                       p.code AS promotion_code,
                       COALESCE((
                           SELECT TOP 1 pm.status
                           FROM dbo.fitfood_payments pm
                           WHERE pm.order_id = o.id
                           ORDER BY pm.id DESC
                       ), N'Chưa thanh toán') AS payment_status
                FROM dbo.fitfood_orders o
                JOIN dbo.fitfood_users u ON u.id = o.user_id
                LEFT JOIN dbo.fitfood_deliveries d ON d.order_id = o.id
                LEFT JOIN dbo.fitfood_customer_profiles cp ON cp.user_id = u.id
                LEFT JOIN dbo.fitfood_promotions p ON p.id = o.promotion_id
                WHERE o.id = ?
                """ + (employee ? " AND o.assigned_staff_id = ?" : "");

        RowMapper<Map<String, Object>> mapper = (rs, row) -> {
            Map<String, Object> m = new LinkedHashMap<>();

            Timestamp ts = rs.getTimestamp("placed_at");

            m.put("id", rs.getLong("id"));
            m.put("placedAt", ts == null ? null : ts.toLocalDateTime());
            m.put("customerName", rs.getString("full_name"));
            m.put("email", rs.getString("email"));
            m.put("phone", rs.getString("phone"));
            m.put("address", rs.getString("address"));
            m.put("status", rs.getString("status"));
            m.put("paymentStatus", rs.getString("payment_status"));
            m.put("note", rs.getString("note") == null ? "" : rs.getString("note"));
            m.put("subtotal", rs.getBigDecimal("subtotal"));
            m.put("discount", rs.getBigDecimal("discount"));
            m.put("deliveryFee", rs.getBigDecimal("delivery_fee"));
            m.put("total", rs.getBigDecimal("total"));
            m.put("promotionCode", rs.getString("promotion_code") == null
                    ? "Không áp dụng"
                    : rs.getString("promotion_code"));

            return m;
        };

        List<Map<String, Object>> orders = employee
                ? jdbc.query(sql, mapper, id, employeeId)
                : jdbc.query(sql, mapper, id);

        if (orders.isEmpty()) {
            return "redirect:/admin/orders";
        }

        List<Map<String, Object>> items = jdbc.query("""
                SELECT CONCAT(product_name, N' · ' + combo_variant) product_name, quantity, unit_price, line_total
                FROM dbo.fitfood_order_items
                WHERE order_id = ?
                ORDER BY id
                """, (rs, row) -> {

            Map<String, Object> item = new LinkedHashMap<>();

            item.put("productName", rs.getString("product_name"));
            item.put("quantity", rs.getInt("quantity"));
            item.put("unitPrice", rs.getBigDecimal("unit_price"));
            item.put("lineTotal", rs.getBigDecimal("line_total"));

            return item;

        }, id);

        String currentStatus = (String) orders.get(0).get("status");
        model.addAttribute("nextStatuses", ORDER_STATUSES.stream()
                .filter(status -> canUpdateStatus(currentStatus, status))
                .toList());
        model.addAttribute("invoice", orders.get(0));
        model.addAttribute("items", items);

        return "admin-invoice-detail";
    }

    @PostMapping("/{id}/payment-status")
    @Transactional
    public String updatePaymentStatus(
            @PathVariable long id,
            @RequestParam String paymentStatus,
            RedirectAttributes redirect) {

        if (!"Đã thanh toán".equals(paymentStatus)
                && !"Chưa thanh toán".equals(paymentStatus)) {

            redirect.addFlashAttribute(
                    "error", "Trạng thái thanh toán không hợp lệ.");

            return "redirect:/admin/orders";
        }

        int updated = jdbc.update("""
                UPDATE dbo.fitfood_payments
                SET status = ?,
                    paid_at = CASE
                        WHEN ? = N'Đã thanh toán'
                        THEN COALESCE(paid_at, SYSDATETIME())
                        ELSE NULL
                    END
                WHERE id = (
                    SELECT TOP 1 id
                    FROM dbo.fitfood_payments
                    WHERE order_id = ?
                    ORDER BY id DESC
                )
                AND payment_method IN (
                    N'COD',
                    N'Thanh toán khi nhận hàng (COD)'
                )
                AND status <> N'Đã hủy'
                AND EXISTS (
                    SELECT 1
                    FROM dbo.fitfood_orders o
                    WHERE o.id = ?
                    AND o.status NOT IN (
                        N'Đã hủy',
                        N'Giao thất bại'
                    )
                )
                """, paymentStatus, paymentStatus, id, id);

        if (updated > 0) {
            redirect.addFlashAttribute(
                    "success", "Cập nhật thanh toán thành công.");
        } else {
            redirect.addFlashAttribute(
                    "error", "Không thể cập nhật thanh toán đơn này.");
        }

        return "redirect:/admin/orders";
    }

    @PostMapping("/{id}/status")
    @Transactional
    public String updateStatus(
            @PathVariable long id,
            @RequestParam String status,
            @RequestParam(defaultValue = "false") boolean returnToDetail,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "all") String filter,
            Authentication authentication,
            RedirectAttributes redirect) {
        Map<String, Object> result = updateStatusInternal(id, status, authentication);
        if (Boolean.TRUE.equals(result.get("ok"))) {
            redirect.addFlashAttribute(FLASH_SUCCESS, result.get("message"));
        } else {
            redirect.addFlashAttribute(FLASH_ERROR, result.get("message"));
        }
        return returnToDetail ? REDIRECT_ORDERS + "/" + id : REDIRECT_ORDERS;
    }

    @PostMapping(value = "/{id}/status", headers = "X-Requested-With=XMLHttpRequest")
    @Transactional
    public ResponseEntity<Map<String, Object>> updateStatusAjax(
            @PathVariable long id,
            @RequestParam String status,
            Authentication authentication) {
        Map<String, Object> result = updateStatusInternal(id, status, authentication);
        boolean ok = Boolean.TRUE.equals(result.get("ok"));
        return ResponseEntity.status(ok ? 200 : 400).body(result);
    }

    private Map<String, Object> updateStatusInternal(long id, String status, Authentication authentication) {
        boolean employee = isEmployee(authentication);
        Long employeeId = employee ? userId(authentication) : null;

        if (!VALID_STATUSES.contains(status)) {
            return Map.of("ok", false, "message", "Trạng thái đơn hàng không hợp lệ.");
        }

        String statusQuery = """
                SELECT status
                FROM dbo.fitfood_orders WITH (UPDLOCK, HOLDLOCK)
                WHERE id = ?
                """ + (employee ? " AND assigned_staff_id = ?" : "");
        List<String> currentStatuses = employee ? jdbc.query(statusQuery,
                (rs, rowNum) -> rs.getString("status"),
                id, employeeId)
                : jdbc.query(statusQuery,
                        (rs, rowNum) -> rs.getString("status"), id);

        if (currentStatuses.isEmpty()) {
            return Map.of("ok", false, "message", "Không tìm thấy đơn hàng.");
        }

        String currentStatus = currentStatuses.get(0);
        if (!canUpdateStatus(currentStatus, status)) {
            return Map.of("ok", false, "message",
                    "Không thể chuyển trạng thái từ " + currentStatus + " sang " + status + ".");
        }

        jdbc.update("""
                UPDATE dbo.fitfood_orders
                SET status = ?,
                    admin_notification_read_at = CASE WHEN ? = 0 THEN COALESCE(admin_notification_read_at, SYSUTCDATETIME()) ELSE admin_notification_read_at END,
                    staff_assignment_read_at = CASE WHEN ? = 1 THEN COALESCE(staff_assignment_read_at, SYSUTCDATETIME()) ELSE staff_assignment_read_at END
                WHERE id = ?
                  AND (? = 0 OR assigned_staff_id = ?)
                """, status, employee ? 1 : 0, employee ? 1 : 0, id, employee ? 1 : 0, employeeId);

        if ("Đang giao".equals(status)) {
            jdbc.update("""
                    UPDATE dbo.fitfood_deliveries
                    SET status = N'Đang giao',
                        sent_at = COALESCE(sent_at, SYSDATETIME())
                    WHERE order_id = ?
                      AND status <> N'Đã giao'
                    """, id);
        } else if ("Hoàn thành".equals(status)) {
            jdbc.update("""
                    UPDATE dbo.fitfood_deliveries
                    SET status = N'Đã giao',
                        sent_at = COALESCE(sent_at, SYSDATETIME()),
                        delivered_at = COALESCE(delivered_at, SYSDATETIME())
                    WHERE order_id = ?
                    """, id);
            jdbc.update("""
                    UPDATE dbo.fitfood_payments
                    SET status = N'Đã thanh toán',
                        paid_at = COALESCE(paid_at, SYSDATETIME())
                    WHERE order_id = ?
                      AND payment_method IN (N'COD', N'Thanh toán khi nhận hàng (COD)')
                      AND status = N'Chưa thanh toán'
                    """, id);
        } else if ("Đã hủy".equals(status)) {
            promotionUsage.releaseForOrder(id);
            combos.release(id);
            toppingStock.release(id);

            jdbc.update("""
                    UPDATE dbo.fitfood_deliveries
                    SET status = N'Giao thất bại'
                    WHERE order_id = ?
                      AND status <> N'Đã giao'
                    """, id);
        } else if ("Đang xử lý".equals(status)) {
            jdbc.update("""
                    UPDATE dbo.fitfood_deliveries
                    SET status = N'Chờ giao',
                        delivered_at = NULL
                    WHERE order_id = ?
                      AND status NOT IN (N'Đã giao', N'Giao thất bại')
                    """, id);
        }

        String paymentStatus = jdbc.query("""
                SELECT TOP 1 status
                FROM dbo.fitfood_payments
                WHERE order_id = ?
                ORDER BY id DESC
                """, (rs, rowNum) -> rs.getString("status"), id).stream().findFirst().orElse("");

        return Map.of(
                "ok", true,
                "message", "Cập nhật trạng thái đơn #" + id + " thành công.",
                "newStatus", status,
                "paymentStatus", paymentStatus);
    }

    /**
     * POST /admin/orders/{id}/delete
     * Xóa hẳn 1 đơn hàng khỏi database, kèm các dòng con phụ thuộc vào nó.
     *
     * Chỉ cho xóa khi đơn "chưa phát sinh nghiệp vụ thật":
     * - trạng thái là "Chờ xác nhận" hoặc "Đã hủy" (DELETABLE_STATUSES)
     * - chưa xuất hóa đơn (fitfood_invoices)
     * - chưa có khoản thanh toán nào "Đã thanh toán" (fitfood_payments)
     * - phiếu giao (nếu có) chưa ở trạng thái "Đang giao" / "Đã giao"
     * Các đơn còn lại phải giữ lại để không làm sai báo cáo doanh thu / lịch sử
     * giao hàng.
     *
     * @Transactional: toàn bộ các câu DELETE bên dưới chạy trong CÙNG 1 transaction
     *                 -
     *                 nếu 1 câu lỗi thì tất cả được rollback, không bao giờ xảy ra
     *                 cảnh xóa được
     *                 order_items mà đơn hàng vẫn còn (dữ liệu "mồ côi").
     */
    @PostMapping("/{id}/delete")
    @PreAuthorize("hasRole('ADMIN')")
    @jakarta.annotation.PostConstruct
    public void ensureAdminHiddenColumn() {
        jdbc.execute("""
            IF COL_LENGTH(N'dbo.fitfood_orders', N'admin_hidden') IS NULL
                ALTER TABLE dbo.fitfood_orders ADD admin_hidden BIT NOT NULL DEFAULT 0;
            """);
    }

    @PostMapping({"/{id}/delete", "/{id}/toggle-hide"})
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public String delete(@PathVariable long id,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "all") String filter,
            RedirectAttributes redirect) {
        redirect.addAttribute(PARAM_KEYWORD, keyword);
        redirect.addAttribute(PARAM_FILTER, filter);
        Map<String, Object> result = toggleHideOrderInternal(id);
        boolean ok = Boolean.TRUE.equals(result.get("ok"));
        redirect.addFlashAttribute(ok ? FLASH_SUCCESS : FLASH_ERROR, result.get("message"));
        return REDIRECT_ORDERS;
    }

    @PostMapping(value = {"/{id}/delete", "/{id}/toggle-hide"}, headers = "X-Requested-With=XMLHttpRequest")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<Map<String, Object>> deleteAjax(@PathVariable long id) {
        Map<String, Object> result = toggleHideOrderInternal(id);
        return Boolean.TRUE.equals(result.get("ok"))
                ? ResponseEntity.ok(result)
                : ResponseEntity.badRequest().body(result);
    }

    private Map<String, Object> toggleHideOrderInternal(long id) {
        List<Boolean> rows = jdbc.query(
                "SELECT CAST(COALESCE(admin_hidden, 0) AS BIT) AS admin_hidden FROM dbo.fitfood_orders WHERE id = ?",
                (rs, rowNum) -> rs.getBoolean("admin_hidden"),
                id);
        if (rows.isEmpty()) {
            return Map.of("ok", false, "message", "Không tìm thấy đơn hàng.");
        }
        boolean nextHidden = !rows.get(0);
        jdbc.update("UPDATE dbo.fitfood_orders SET admin_hidden = ? WHERE id = ?", nextHidden ? 1 : 0, id);
        return Map.of(
                "ok", true,
                "hidden", nextHidden,
                "message", nextHidden
                        ? "Đã ẩn đơn hàng #" + id + " xuống cuối danh sách."
                        : "Đã hiện lại đơn hàng #" + id + "."
        );
    }

    /**
     * Kết quả kiểm tra trước khi xóa đơn hàng (dùng riêng trong method delete()).
     */
    private record OrderDeleteCheck(String status, int invoiceCount, int paidCount, int shippingCount) {
    }

    /**
     * DTO (Data Transfer Object) đại diện cho 1 dòng trong bảng danh sách đơn hàng.
     * Đây KHÔNG phải Entity/JPA - chỉ là object thuần Java để mang dữ liệu từ
     * RowMapper (trong method list()) ra tới template Thymeleaf.
     *
     * Dùng "record" (Java 17+): tự sinh constructor + accessor (id(), placedAt(),
     * ...) +
     * equals/hashCode/toString, không cần viết tay. Thymeleaf hiểu ${order.id},
     * ${order.placedAt}
     * và tự gọi đúng accessor tương ứng, nên template HTML không cần thay đổi gì.
     */
    public record OrderRow(
            long id,
            LocalDateTime placedAt,
            String customerName,
            String email,
            String phone,
            String address,
            String status,
            String paymentStatus,
            String paymentMethod,
            BigDecimal total,
            int itemCount,
            Long assignedStaffId,
            String assignedStaffName,
            boolean adminHidden) {
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("hasRole('ADMIN')")
    public String assign(@PathVariable long id,
            @RequestParam(required = false) Long assignedStaffId,
            RedirectAttributes redirect) {
        Map<String, Object> result = assignStaffInternal(id, assignedStaffId);
        boolean ok = Boolean.TRUE.equals(result.get("ok"));
        redirect.addFlashAttribute(ok ? FLASH_SUCCESS : FLASH_ERROR, result.get("message"));
        return REDIRECT_ORDERS;
    }

    @PostMapping(value = "/{id}/assign", headers = "X-Requested-With=XMLHttpRequest")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> assignAjax(@PathVariable long id,
            @RequestParam(required = false) Long assignedStaffId) {
        Map<String, Object> result = assignStaffInternal(id, assignedStaffId);
        return Boolean.TRUE.equals(result.get("ok"))
                ? ResponseEntity.ok(result)
                : ResponseEntity.badRequest().body(result);
    }

    private Map<String, Object> assignStaffInternal(long id, Long assignedStaffId) {
        if (assignedStaffId != null) {
            Integer employeeExists = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM dbo.fitfood_users
                    WHERE id = ? AND role = N'EMPLOYEE' AND enabled = 1
                    """, Integer.class, assignedStaffId);
            if (employeeExists == null || employeeExists == 0) {
                return Map.of("ok", false, "message", "Nhân viên được chọn không hợp lệ.");
            }
        }
        int updated = jdbc.update("""
                UPDATE o
                SET assigned_staff_id = requested.staff_id,
                    staff_assigned_at = CASE
                        WHEN requested.staff_id IS NULL THEN NULL
                        WHEN o.assigned_staff_id = requested.staff_id THEN o.staff_assigned_at
                        ELSE SYSUTCDATETIME()
                    END,
                    staff_assignment_read_at = CASE
                        WHEN o.assigned_staff_id = requested.staff_id THEN o.staff_assignment_read_at
                        ELSE NULL
                    END
                FROM dbo.fitfood_orders o
                CROSS JOIN (SELECT CAST(? AS BIGINT) AS staff_id) requested
                WHERE o.id = ?
                  AND o.status NOT IN (N'Hoàn thành', N'Đã hủy')
                """, assignedStaffId, id);
        if (updated == 1) {
            if (assignedStaffId == null) {
                return Map.of("ok", true, "message", "Đã gỡ nhân viên phụ trách (để Chưa giao) cho đơn #" + id + ".");
            }
            return Map.of("ok", true, "message", "Đã cập nhật nhân viên phụ trách đơn #" + id + ".");
        }
        return Map.of("ok", false, "message", "Không thể giao đơn không tồn tại, đã hoàn thành hoặc đã hủy.");
    }

    private boolean isEmployee(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_EMPLOYEE".equals(authority.getAuthority()));
    }

    private Long userId(Authentication authentication) {
        return jdbc.queryForObject("SELECT id FROM dbo.fitfood_users WHERE email = ?", Long.class,
                authentication.getName());
    }

}
