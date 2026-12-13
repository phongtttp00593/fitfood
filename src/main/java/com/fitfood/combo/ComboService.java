package com.fitfood.combo;

import com.fitfood.category.CartItem;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ComboService {
    private final JdbcTemplate db;

    public ComboService(JdbcTemplate db) {
        this.db = db;
    }

    @PostConstruct
    void schema() {
        db.execute("""
            IF OBJECT_ID('dbo.fitfood_combos','U') IS NULL
            CREATE TABLE dbo.fitfood_combos (
                id bigint IDENTITY PRIMARY KEY, title nvarchar(80) NOT NULL,
                percent_off int NOT NULL, starts_at datetime2 NOT NULL, ends_at datetime2 NOT NULL,
                quota int NOT NULL, sold int NOT NULL DEFAULT 0, enabled bit NOT NULL DEFAULT 1,
                CHECK (sold BETWEEN 0 AND quota AND starts_at < ends_at AND percent_off BETWEEN 0 AND 100))
            """);
        db.execute("""
            IF COL_LENGTH('dbo.fitfood_combos','cover_image') IS NULL
            ALTER TABLE dbo.fitfood_combos ADD cover_image varbinary(max) NULL
            """);
        db.execute("""
            IF OBJECT_ID('dbo.fitfood_combo_items','U') IS NULL
            CREATE TABLE dbo.fitfood_combo_items (
                combo_id bigint REFERENCES dbo.fitfood_combos(id),
                product_id bigint REFERENCES dbo.fitfood_products(id),
                portions int NOT NULL CHECK (portions > 0), PRIMARY KEY(combo_id, product_id))
            """);
        db.execute("""
            IF COL_LENGTH('dbo.fitfood_order_items','combo_id') IS NULL
            ALTER TABLE dbo.fitfood_order_items ADD combo_id bigint NULL REFERENCES dbo.fitfood_combos(id),
                combo_returned bit NOT NULL DEFAULT 0
            """);
    }

    public record Dish(long id, String name, BigDecimal price, int stock, int portions, String image) {}

    public record Offer(long id, String title, int percent, LocalDateTime start, LocalDateTime end,
                        int quota, int sold, boolean enabled, boolean hasCover, List<Dish> dishes) {
        public BigDecimal total() {
            return dishes.stream().map(d -> d.price.multiply(BigDecimal.valueOf(d.portions)))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public BigDecimal price() {
            return total().multiply(BigDecimal.valueOf(100 - percent)).movePointLeft(2)
                    .setScale(0, RoundingMode.HALF_UP);
        }

        public String contents() {
            return dishes.stream().map(d -> d.portions + " × " + d.name).collect(Collectors.joining(", "));
        }

        public String label() {
            return "Combo " + title + " · " + contents();
        }

        public int available() {
            return Math.min(quota - sold, dishes.stream().mapToInt(d -> d.stock / d.portions).min().orElse(0));
        }

        boolean inWindow(LocalDateTime now) {
            return enabled && !now.isBefore(start) && now.isBefore(end);
        }

        public String status() {
            LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            if (!enabled) return "Tạm dừng";
            if (now.isBefore(start)) return "Sắp mở bán";
            if (!inWindow(now)) return "Đã kết thúc";
            if (available() < 1) return "Hết suất";
            if (label().length() > 150) return "Tên món quá dài";
            return "Đang bán";
        }

        public boolean allows(int quantity) {
            return quantity > 0 && quantity <= available() && label().length() <= 150
                    && inWindow(LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }

    public List<Offer> list(Long id) {
        Map<Long, Offer> offers = new LinkedHashMap<>();
        db.query("""
            SELECT c.id, c.title, c.percent_off, c.starts_at, c.ends_at, c.quota, c.sold, c.enabled,
                   CASE WHEN c.cover_image IS NULL THEN 0 ELSE 1 END has_cover,
                   p.id pid, p.name, p.price, p.image_url, i.portions,
                   CASE WHEN p.active=1 THEN p.stock ELSE 0 END remaining
            FROM dbo.fitfood_combos c JOIN dbo.fitfood_combo_items i ON i.combo_id=c.id
            JOIN dbo.fitfood_products p ON p.id=i.product_id
            """ + (id == null ? "" : " WHERE c.id=? ") + " ORDER BY c.id DESC,p.id", rs -> {
                long key = rs.getLong("id");
                if (!offers.containsKey(key)) {
                    offers.put(key, new Offer(key, rs.getString("title"), rs.getInt("percent_off"),
                            rs.getTimestamp("starts_at").toLocalDateTime(), rs.getTimestamp("ends_at").toLocalDateTime(),
                            rs.getInt("quota"), rs.getInt("sold"), rs.getBoolean("enabled"),
                            rs.getBoolean("has_cover"), new ArrayList<>()));
                }
                offers.get(key).dishes.add(new Dish(rs.getLong("pid"), rs.getString("name"),
                        rs.getBigDecimal("price"), rs.getInt("remaining"), rs.getInt("portions"), rs.getString("image_url")));
            }, id == null ? new Object[0] : new Object[]{id});
        return List.copyOf(offers.values());
    }

    public Offer find(long id) {
        return list(id).stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Không tìm thấy combo."));
    }

    public Optional<byte[]> cover(long id) {
        return db.query("SELECT cover_image FROM dbo.fitfood_combos WHERE id=? AND cover_image IS NOT NULL",
                (rs, row) -> rs.getBytes(1), id).stream().findFirst();
    }

    public List<Long> coveredCombosInCart(long cartId) {
        return db.queryForList("""
            SELECT c.id FROM dbo.fitfood_combos c
            JOIN dbo.fitfood_cart_items i ON i.combo_id=c.id
            WHERE i.cart_id=? AND c.cover_image IS NOT NULL
            """, Long.class, cartId);
    }

    @Transactional
    public void create(String title, int percent, LocalDateTime start, LocalDateTime end,
                       int quota, Map<Long,Integer> portions, byte[] cover) {
        if (title.isBlank() || title.length() > 80 || percent < 0 || percent > 100 ||
                !start.isBefore(end) || quota < 1 || portions.size() < 2) {
            throw new IllegalArgumentException("Chọn ít nhất hai món khác nhau và kiểm tra tên, thời gian, mức giảm và số suất.");
        }
        Long id = db.queryForObject("""
            INSERT INTO dbo.fitfood_combos(title,percent_off,starts_at,ends_at,quota)
            OUTPUT INSERTED.id VALUES(?,?,?,?,?)
            """, Long.class, title, percent, start, end, quota);
        portions.forEach((product, count) -> {
            if (count < 1 || count > 99 || db.update("""
                INSERT INTO dbo.fitfood_combo_items(combo_id,product_id,portions)
                SELECT ?,id,? FROM dbo.fitfood_products WHERE id=? AND active=1
                """, id, count, product) != 1) throw new IllegalArgumentException("Món hoặc số phần không hợp lệ.");
        });
        if (find(id).label().length() > 150)
            throw new IllegalArgumentException("Tên combo và danh sách món vượt 150 ký tự trên hóa đơn. Hãy rút ngắn tên hoặc bớt món.");
        if (cover != null) saveCover(id, cover);
    }

    private void saveCover(long id, byte[] cover) {
        db.update("UPDATE dbo.fitfood_combos SET cover_image=? WHERE id=?", cover, id);
    }

    @Transactional
    public void configure(long id, int percent, LocalDateTime start, LocalDateTime end, int quota,
                          boolean enabled, byte[] cover, boolean removeCover) {
        if (percent < 0 || percent > 100 || !start.isBefore(end) || quota < 1 || db.update("""
            UPDATE dbo.fitfood_combos SET percent_off=?, starts_at=?, ends_at=?, quota=?, enabled=?
            WHERE id=? AND sold<=?
            """, percent,start,end,quota,enabled,id,quota) != 1)
            throw new IllegalArgumentException("Kiểm tra thời gian, mức giảm và tổng số suất. Tổng phải ít nhất bằng số đã bán.");
        if (cover != null) saveCover(id, cover);
        else if (removeCover) db.update("UPDATE dbo.fitfood_combos SET cover_image=NULL WHERE id=?", id);
    }

    // Called inside checkout. Conditional updates serialize competing purchases.
    public boolean reserve(CartItem item) {
        int qty = item.getQuantity();
        if (db.update("""
            UPDATE dbo.fitfood_combos SET sold=sold+?
            WHERE id=? AND enabled=1 AND quota-sold>=?
            """, qty,item.getComboId(),qty) != 1) return false;
        Offer offer = find(item.getComboId());
        if (offer.inWindow(LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))) &&
                offer.price().compareTo(item.getUnitPrice()) == 0 && offer.label().equals(item.getComboLabel())) {
            for (Dish dish : offer.dishes) {
                int needed = dish.portions * qty;
                if (db.update("""
                    UPDATE dbo.fitfood_products SET stock=stock-?
                    WHERE id=? AND active=1 AND stock>=? AND price=?
                    """, needed,dish.id,needed,dish.price) != 1) return false;
            }
            return true;
        }
        return false;
    }

    public void release(long orderId) {
        var lines = db.queryForList("""
            UPDATE dbo.fitfood_order_items SET combo_returned=1
            OUTPUT INSERTED.combo_id, INSERTED.quantity
            WHERE order_id=? AND combo_id IS NOT NULL AND combo_returned=0
            """, orderId);
        for (var line : lines) {
            Object id = line.get("combo_id"), qty = line.get("quantity");
            db.update("UPDATE dbo.fitfood_combos SET sold=sold-? WHERE id=?",qty,id);
            db.update("""
                UPDATE p SET stock=stock+i.portions*? FROM dbo.fitfood_products p
                JOIN dbo.fitfood_combo_items i ON i.product_id=p.id WHERE i.combo_id=?
                """,qty,id);
        }
    }
}
