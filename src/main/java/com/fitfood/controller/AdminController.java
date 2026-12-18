package com.fitfood.controller;

import com.fitfood.category.FoodCategory;
import com.fitfood.category.FoodCategoryRepository;
import com.fitfood.category.Product;
import com.fitfood.category.ProductRepository;

import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

import java.math.BigDecimal;
import java.math.RoundingMode;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

import java.sql.Timestamp;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.Model;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.format.annotation.DateTimeFormat;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final JdbcTemplate jdbc;
    private final ProductRepository productRepository;
    private final FoodCategoryRepository categoryRepository;

    public AdminController(
            ProductRepository productRepository,
            FoodCategoryRepository categoryRepository,
            JdbcTemplate jdbc) {

        this.jdbc = jdbc;
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasRole('EMPLOYEE')")
    public String admin(
            Model model,

            @RequestParam(name = "period", defaultValue = "week")
            String period,

            @RequestParam(name = "fromDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate fromDate,

            @RequestParam(name = "toDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate toDate) {

        LocalDate today = LocalDate.now(
                ZoneId.of("Asia/Ho_Chi_Minh"));

        LocalDate month = today.withDayOfMonth(1);
        LocalDate end = today.plusDays(1);

        // Điều kiện tính doanh thu
        String paid = """
            o.status = N'Hoàn thành'
            AND EXISTS (
                SELECT 1
                FROM dbo.fitfood_deliveries d
                WHERE d.order_id = o.id
                  AND d.status = N'Đã giao'
            )
            AND EXISTS (
                SELECT 1
                FROM dbo.fitfood_payments p
                WHERE p.order_id = o.id
                  AND p.status = N'Đã thanh toán'
            )
            """;

        // ==========================================
        // THÔNG TIN TỔNG QUAN
        // ==========================================

        model.addAttribute("monthLabel",
                today.format(
                        DateTimeFormatter.ofPattern("MM/yyyy")));

        model.addAttribute("revenue",
                revenue(month, end, paid));

        model.addAttribute("totalOrders",
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM dbo.fitfood_orders",
                        Integer.class));

        model.addAttribute("totalProducts",
                productRepository.count());

        model.addAttribute("activeProducts",
                productRepository.findAll()
                        .stream()
                        .filter(Product::isActive)
                        .count());

        model.addAttribute("totalCustomers",
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM dbo.fitfood_users
                        WHERE role = 'USER'
                        """,
                        Integer.class));

        // ==========================================
        // XỬ LÝ BỘ LỌC DOANH THU
        // ==========================================

        LocalDate startDate;
        LocalDate endDate;

        String filterLabel;
        String filterError = null;

        switch (period) {

            case "day":

                startDate = today;
                endDate = today;

                filterLabel = "Doanh thu hôm nay";

                break;

            case "month":

                startDate = today.withDayOfMonth(1);
                endDate = today;

                filterLabel = "Doanh thu tháng này";

                break;

            case "year":

                startDate = today.withDayOfYear(1);
                endDate = today;

                filterLabel = "Doanh thu năm nay";

                break;

            case "custom":

                if (fromDate == null
                        || toDate == null
                        || fromDate.isAfter(toDate)
                        || toDate.isAfter(today)
                        || ChronoUnit.DAYS.between(
                                fromDate, toDate) > 1825) {

                    period = "week";

                    startDate = today.minusDays(6);
                    endDate = today;

                    filterLabel = "Doanh thu 7 ngày gần nhất";

                    filterError = "Khoảng thời gian không hợp lệ. "
                            + "Vui lòng chọn lại, tối đa 1826 ngày.";

                } else {

                    startDate = fromDate;
                    endDate = toDate;

                    DateTimeFormatter formatter =
                            DateTimeFormatter.ofPattern("dd/MM/yyyy");

                    filterLabel = "Doanh thu từ "
                            + startDate.format(formatter)
                            + " đến "
                            + endDate.format(formatter);
                }

                break;

            case "week":
            default:

                period = "week";

                startDate = today.minusDays(6);
                endDate = today;

                filterLabel = "Doanh thu 7 ngày gần nhất";

                break;
        }

        model.addAttribute("period", period);
        model.addAttribute("fromDate", startDate);
        model.addAttribute("toDate", endDate);
        model.addAttribute("today", today);
        model.addAttribute("filterLabel", filterLabel);
        model.addAttribute("filterError", filterError);

        // ==========================================
        // LẤY DỮ LIỆU DOANH THU TỪ SQL SERVER
        // ==========================================

        String revenueSql = """
                SELECT
                    CAST(o.placed_at AS DATE) AS revenue_date,
                    COALESCE(SUM(o.total), 0) AS revenue
                FROM dbo.fitfood_orders o
                WHERE o.placed_at >= ?
                  AND o.placed_at < ?
                  AND
                """ + paid + """
                GROUP BY CAST(o.placed_at AS DATE)
                """;

        Map<LocalDate, BigDecimal> revenueMap =
                new HashMap<>();

        jdbc.query(
                revenueSql,
                rs -> {

                    LocalDate date = rs
                            .getDate("revenue_date")
                            .toLocalDate();

                    BigDecimal value =
                            rs.getBigDecimal("revenue");

                    revenueMap.put(date, value);
                },

                Timestamp.valueOf(
                        startDate.atStartOfDay()),

                Timestamp.valueOf(
                        endDate.plusDays(1).atStartOfDay())
        );

        // ==========================================
        // XỬ LÝ DỮ LIỆU BIỂU ĐỒ
        // ==========================================

        List<Map<String, Object>> days =
                new ArrayList<>();

        BigDecimal max = BigDecimal.ZERO;
        BigDecimal sum = BigDecimal.ZERO;

        long numberOfDays = ChronoUnit.DAYS.between(
                startDate, endDate) + 1;

        // Lọc năm hoặc khoảng dài sẽ gom theo tháng
        boolean groupByMonth =
                "year".equals(period) || numberOfDays > 31;

        LocalDate current = startDate;

        while (!current.isAfter(endDate)) {

            LocalDate bucketEnd;

            if (groupByMonth) {

                bucketEnd = YearMonth.from(current)
                        .atEndOfMonth();

            } else {

                bucketEnd = current;
            }

            if (bucketEnd.isAfter(endDate)) {

                bucketEnd = endDate;
            }

            BigDecimal value = BigDecimal.ZERO;

            for (LocalDate date = current;
                    !date.isAfter(bucketEnd);
                    date = date.plusDays(1)) {

                value = value.add(
                        revenueMap.getOrDefault(
                                date, BigDecimal.ZERO));
            }

            String label = current.format(
                    DateTimeFormatter.ofPattern(
                            groupByMonth
                                    ? "MM/yyyy"
                                    : "dd/MM"));

            Map<String, Object> item = new HashMap<>();

            item.put("label", label);
            item.put("value", value);

            days.add(item);

            max = max.max(value);
            sum = sum.add(value);

            current = bucketEnd.plusDays(1);
        }

        // ==========================================
        // TÍNH TRỤC VÀ CHIỀU CAO CỘT BIỂU ĐỒ
        // ==========================================

        BigDecimal step;

        if (max.signum() == 0) {

            step = BigDecimal.valueOf(20000);

        } else {

            step = max.divide(
                    BigDecimal.valueOf(5),
                    0,
                    RoundingMode.CEILING
            ).max(BigDecimal.ONE);
        }

        BigDecimal ceiling =
                step.multiply(BigDecimal.valueOf(5));

        List<BigDecimal> axes = new ArrayList<>();

        for (int i = 5; i >= 0; i--) {

            axes.add(
                    step.multiply(BigDecimal.valueOf(i)));
        }

        for (Map<String, Object> day : days) {

            BigDecimal value =
                    (BigDecimal) day.get("value");

            BigDecimal height = value
                    .multiply(BigDecimal.valueOf(100))
                    .divide(
                            ceiling,
                            2,
                            RoundingMode.HALF_UP);

            day.put("height", height);
        }

        model.addAttribute("days", days);
        model.addAttribute("axes", axes);
        model.addAttribute("weekRevenue", sum);

        // ==========================================
        // THỐNG KÊ TRẠNG THÁI ĐƠN HÀNG
        // ==========================================

        List<Map<String, Object>> statuses =
                jdbc.queryForList("""
                    SELECT status, COUNT(*) AS n
                    FROM dbo.fitfood_orders
                    GROUP BY status
                    """);

        List<Map<String, Object>> groups =
                new ArrayList<>();

        String[] names = {
            "Hoàn thành",
            "Đang giao",
            "Đang xử lý",
            "Chờ xác nhận",
            "Đã hủy",
            "Khác"
        };

        String[] colors = {
            "#2f6f5a",
            "#56afe0",
            "#b8862b",
            "#dcc07e",
            "#9b2c1f",
            "#9ca3af"
        };

        int[] counts = new int[names.length];

        int total = 0;

        for (Map<String, Object> row : statuses) {

            String status =
                    String.valueOf(row.get("status"));

            int index = java.util.Arrays
                    .asList(names)
                    .indexOf(status);

            int n = ((Number) row.get("n"))
                    .intValue();

            counts[index < 0 ? 5 : index] += n;

            total += n;
        }

        StringBuilder gradient =
                new StringBuilder("conic-gradient(");

        int cumulative = 0;

        for (int i = 0; i < names.length; i++) {

            if (i == 5 && counts[i] == 0) {
                continue;
            }

            groups.add(Map.of(
                    "name", names[i],
                    "color", colors[i],
                    "count", counts[i]
            ));

            if (counts[i] == 0 || total == 0) {
                continue;
            }

            if (cumulative > 0) {
                gradient.append(", ");
            }

            gradient.append(colors[i])
                    .append(' ')
                    .append(100.0 * cumulative / total)
                    .append("% ");

            cumulative += counts[i];

            gradient.append(
                    100.0 * cumulative / total)
                    .append('%');
        }

        model.addAttribute("statusGroups", groups);
        model.addAttribute("statusTotal", total);

        model.addAttribute(
                "donutBackground",
                total == 0
                        ? "#e5e7eb"
                        : gradient.append(')').toString()
        );

        // ==========================================
        // ĐƠN HÀNG GẦN ĐÂY
        // ==========================================

        model.addAttribute(
                "recentOrders",
                jdbc.queryForList("""
                    SELECT TOP 5
                        o.id AS orderId,
                        COALESCE(
                            u.full_name,
                            N'Khách hàng'
                        ) AS customerName,
                        CONVERT(
                            varchar(10),
                            o.placed_at,
                            103
                        ) AS orderDate,
                        o.total,
                        o.status
                    FROM dbo.fitfood_orders o
                    LEFT JOIN dbo.fitfood_users u
                        ON u.id = o.user_id
                    ORDER BY o.placed_at DESC, o.id DESC
                    """)
        );

        // ==========================================
        // MÓN ĂN NỔI BẬT
        // ==========================================

        model.addAttribute(
                "topFoods",
                jdbc.queryForList("""
                    SELECT TOP 3
                        pr.id,
                        pr.name,
                        pr.image_url AS imageUrl,
                        SUM(oi.quantity) AS sold
                    FROM dbo.fitfood_order_items oi
                    JOIN dbo.fitfood_products pr
                        ON pr.id = oi.product_id
                    JOIN dbo.fitfood_orders o
                        ON o.id = oi.order_id
                    WHERE
                    """ + paid + """
                    GROUP BY pr.id, pr.name, pr.image_url
                    ORDER BY sold DESC, pr.id
                    """)
        );

        // ==========================================
        // SẢN PHẨM TRONG KHO
        // ==========================================

        model.addAttribute(
                "inventory",
                jdbc.queryForList("""
                    SELECT TOP 3
                        p.name,
                        i.stock_quantity
                            - i.reserved_quantity AS available,
                        i.reorder_level AS threshold
                    FROM dbo.fitfood_inventory i
                    JOIN dbo.fitfood_products p
                        ON p.id = i.product_id
                    ORDER BY
                        i.stock_quantity
                            - i.reserved_quantity,
                        p.id
                    """)
        );

        return "admin";
    }

    // ==========================================
    // TÍNH TỔNG DOANH THU
    // ==========================================

    private BigDecimal revenue(
            LocalDate from,
            LocalDate to,
            String paid) {

        return jdbc.queryForObject(
                """
                SELECT COALESCE(SUM(o.total), 0)
                FROM dbo.fitfood_orders o
                WHERE o.placed_at >= ?
                  AND o.placed_at < ?
                  AND
                """ + paid,

                BigDecimal.class,

                Timestamp.valueOf(from.atStartOfDay()),

                Timestamp.valueOf(to.atStartOfDay())
        );
    }

    // ==========================================
    // QUẢN LÝ SẢN PHẨM
    // ==========================================

    @PreAuthorize(
        "@permissionService.allowed(authentication, 'QUAN_LY_SAN_PHAM')"
    )
    @GetMapping("/products")
    public String products(Model model) {

        List<Product> products =
                productRepository.findAll(
                        Sort.by(Sort.Direction.ASC, "id"))
                        .stream()
                        .sorted(java.util.Comparator.comparing(product ->
                                !product.isActive() || product.getStock() == null || product.getStock() <= 0))
                        .toList();

        List<FoodCategory> categories =
                categoryRepository.findAll();

        Map<Long, String> categoryNames =
                categories.stream()
                        .collect(Collectors.toMap(
                                FoodCategory::getId,
                                FoodCategory::getName,
                                (first, second) -> first));

        long activeCount = products.stream()
                .filter(Product::isActive)
                .count();

        long inactiveCount =
                products.size() - activeCount;

        model.addAttribute("products", products);
        model.addAttribute("categoryNames", categoryNames);
        model.addAttribute("totalProducts", products.size());
        model.addAttribute("activeCount", activeCount);
        model.addAttribute("inactiveCount", inactiveCount);
        model.addAttribute("categoryCount", categories.size());

        return "admin-products";
    }
}
