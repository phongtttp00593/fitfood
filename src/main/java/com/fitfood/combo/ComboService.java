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
        db.execute("""
            IF OBJECT_ID('dbo.fitfood_combo_order_dishes','U') IS NULL
            CREATE TABLE dbo.fitfood_combo_order_dishes (
                item_id bigint NOT NULL, product_id bigint NOT NULL, portions int NOT NULL,
                PRIMARY KEY(item_id, product_id))
            """);
        selectionSchema();
    }

    void selectionSchema() {
        db.execute("IF COL_LENGTH('dbo.fitfood_order_items','combo_variant') IS NULL ALTER TABLE dbo.fitfood_order_items ADD combo_variant nvarchar(200)");
        db.execute("IF COL_LENGTH('dbo.fitfood_cart_items','combo_options') IS NULL ALTER TABLE dbo.fitfood_cart_items ADD combo_options varchar(500)");
        db.execute("IF COL_LENGTH('dbo.fitfood_combos','deleted') IS NULL ALTER TABLE dbo.fitfood_combos ADD deleted bit NOT NULL DEFAULT 0");
    }

    // Xóa combo theo ID và trả về kết quả xóa.
    @Transactional
    public boolean delete(long id) {
        if (db.update("UPDATE dbo.fitfood_combos SET deleted=1,enabled=0 WHERE id=? AND deleted=0", id) == 0) return false;
        db.update("DELETE FROM dbo.fitfood_cart_items WHERE combo_id=?", id);
        return true;
    }

    public record Dish(long id, String name, BigDecimal price, int stock, int portions, String image) {}
    public record Choice(long id, String name, BigDecimal extra, int calories, Integer stock) {
        public Choice(long id, String name, BigDecimal extra, int calories) { this(id, name, extra, calories, null); }
        public Choice(long id, String name, BigDecimal extra) { this(id, name, extra, 0); }
    }
    public record Group(long id, String name, boolean required, int limit, List<Choice> choices, boolean multiple) {
        public Group(long id, String name, boolean required, int limit, List<Choice> choices) {
            this(id, name, required, limit, choices, limit > 1);
        }
    }
    public record Selection(String ids, String name, BigDecimal price, long calories, Map<Long,Integer> toppings) {}

    // Lấy các nhóm tùy chọn món cho từng combo.
    public Map<Long,List<Group>> groups(List<Offer> offers) {
        Set<Long> ids = offers.stream().flatMap(o -> o.dishes.stream()).map(Dish::id).collect(Collectors.toSet());
        Map<Long,List<Group>> result = new HashMap<>();
        if (ids.isEmpty()) return result;
        String params = String.join(",", Collections.nCopies(ids.size(), "?"));
        db.query("""
            SELECT g.food_id,g.id,g.group_name,g.is_required,g.allow_multiple,g.max_select,
                   o.id option_id,o.option_name,o.extra_price,o.extra_calories,o.stock
            FROM dbo.food_variant_groups g LEFT JOIN dbo.food_variant_options o
              ON o.group_id=g.id AND o.is_available=1
            WHERE g.food_id IN (""" + params + ") ORDER BY g.food_id,g.sort_order,g.id,o.id", rs -> {
            var list = result.computeIfAbsent(rs.getLong("food_id"), k -> new ArrayList<>());
            long id = rs.getLong("id");
            if (list.isEmpty() || list.get(list.size()-1).id != id) {
                int max = rs.getBoolean("allow_multiple") ? rs.getInt("max_select") : 1;
                list.add(new Group(id, rs.getString("group_name"), rs.getBoolean("is_required"),
                        max > 0 ? max : Integer.MAX_VALUE, new ArrayList<>(), rs.getBoolean("allow_multiple")));
            }
            if (rs.getObject("option_id") != null)
                list.get(list.size()-1).choices.add(new Choice(rs.getLong("option_id"),
                        rs.getString("option_name"), rs.getBigDecimal("extra_price"), rs.getInt("extra_calories"),
                        rs.getObject("stock", Integer.class)));
        }, ids.toArray());
        return result;
    }

    // Các combo đã lưu trước đây chỉ chứa ID, mỗi ID tương ứng một phần.
    public static List<Long> optionIds(String ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<Long> options = new ArrayList<>();
        for (String entry : ids.split(",")) {
            String[] pair = entry.split(":", 2);
            int quantity = pair.length == 1 ? 1 : Integer.parseInt(pair[1]);
            if (quantity < 1 || quantity > 50) throw new IllegalArgumentException("Số lượng topping không hợp lệ.");
            options.addAll(Collections.nCopies(quantity, Long.valueOf(pair[0])));
        }
        return options;
    }

    // Kiểm tra các lựa chọn của khách và tính giá theo món đã chọn.
    public Selection select(Offer offer, List<Long> options) {
        return select(offer, groups(List.of(offer)), options);
    }

    static Selection select(Offer offer, Map<Long,List<Group>> groups, List<Long> options) {
        if (offer.standardOnly(groups)) {
            if (!options.equals(List.of(0L)))
                throw new IllegalArgumentException("Hãy chọn biến thể tiêu chuẩn của combo.");
            return new Selection("0", "Tiêu chuẩn", offer.price(), 0, Map.of());
        }
        Map<Long,Integer> remaining = new TreeMap<>();
        for (Long id : options) {
            if (remaining.merge(id, 1, Integer::sum) > 50)
                throw new IllegalArgumentException("Mỗi loại topping tối đa 50 phần.");
        }
        String ids = remaining.entrySet().stream()
                .map(e -> e.getKey() + (e.getValue() == 1 ? "" : ":" + e.getValue()))
                .collect(Collectors.joining(","));
        Map<Long,Integer> toppings = new HashMap<>();
        long calories = 0;
        List<String> names = new ArrayList<>();
        BigDecimal price = offer.price();
        for (Dish dish : offer.dishes) {
            var variants = groups.getOrDefault(dish.id, List.of());
            List<String> selected = new ArrayList<>();
            for (Group group : variants) {
                int count = 0;
                for (Choice choice : group.choices) {
                    Integer quantity = remaining.remove(choice.id);
                    if (quantity != null) {
                        if (!group.multiple && quantity > 1)
                            throw new IllegalArgumentException("Chỉ chọn một tùy chọn cho " + group.name);
                        count++;
                        selected.add(choice.name + (quantity > 1 ? " × " + quantity : ""));
                        long portions = (long) dish.portions * quantity;
                        price = price.add(choice.extra.multiply(BigDecimal.valueOf(portions)));
                        calories += choice.calories * portions;
                        if (group.multiple) toppings.put(choice.id, Math.toIntExact(portions));
                        if (choice.stock != null && portions > choice.stock)
                            throw new IllegalArgumentException(com.fitfood.controller.ToppingStock.shortage(
                                    choice.name, choice.stock, Math.toIntExact(portions)));
                    }
                }
                if (count > group.limit || (group.required && count == 0))
                    throw new IllegalArgumentException("Kiểm tra lựa chọn " + group.name + " của " + dish.name);
            }
            if (!variants.isEmpty() && selected.isEmpty())
                throw new IllegalArgumentException("Hãy chọn biến thể cho " + dish.name);
            if (!selected.isEmpty()) names.add(dish.name + ": " + String.join(", ", selected));
        }
        if (!remaining.isEmpty() || ids.length() > 500)
            throw new IllegalArgumentException("Lựa chọn không hợp lệ hoặc quá dài.");
        String label = names.isEmpty() ? null : String.join(" • ", names);
        if (label != null && label.length() > 200) {
            label = label.substring(0, 197) + "...";
        }
        return new Selection(ids, label, price, calories, toppings);
    }

    public record Offer(long id, String title, int percent, LocalDateTime start, LocalDateTime end,
                        int quota, int sold, boolean enabled, boolean hasCover, List<Dish> dishes) {
        public boolean standardOnly(Map<Long,List<Group>> groups) {
            return groups == null || dishes.stream().noneMatch(d -> groups.containsKey(d.id));
        }

        // Cộng giá gốc của các món theo số suất.
        public BigDecimal total() {
            return dishes.stream().map(d -> d.price.multiply(BigDecimal.valueOf(d.portions)))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        // Tính giá combo sau khi giảm theo phần trăm.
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

        // Tính số combo còn bán được dựa trên hạn mức và tồn kho món.
        public int available() {
            return Math.min(quota - sold, dishes.stream().mapToInt(d -> d.stock / d.portions).min().orElse(0));
        }

        boolean inWindow(LocalDateTime now) {
            return enabled && !now.isBefore(start) && now.isBefore(end);
        }

        // Xác định trạng thái hiển thị của combo.
        public String status() {
            LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
            if (!enabled) return "Tạm dừng";
            if (now.isBefore(start)) return "Sắp mở bán";
            if (!inWindow(now)) return "Đã kết thúc";
            if (available() < 1) return "Hết suất";
            if (label().length() > 150) return "Tên món quá dài";
            return "Đang bán";
        }

        // Kiểm tra có thể bán đủ số lượng khách yêu cầu hay không.
        public boolean allows(int quantity) {
            return quantity > 0 && quantity <= available() && label().length() <= 150
                    && inWindow(LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }

    // Lấy danh sách combo kèm món ăn. Truyền ID để lấy riêng một combo.
    public List<Offer> list(Long id) {
        Map<Long, Offer> offers = new LinkedHashMap<>();
        db.query("""
            SELECT c.id, c.title, c.percent_off, c.starts_at, c.ends_at, c.quota, c.sold, c.enabled,
                   CASE WHEN c.cover_image IS NULL THEN 0 ELSE 1 END has_cover,
                   p.id pid, p.name, p.price, p.image_url, i.portions,
                   CASE WHEN p.active=1 THEN p.stock ELSE 0 END remaining
            FROM dbo.fitfood_combos c JOIN dbo.fitfood_combo_items i ON i.combo_id=c.id
            JOIN dbo.fitfood_products p ON p.id=i.product_id
            WHERE c.deleted=0
            """ + (id == null ? "" : " AND c.id=? ") + " ORDER BY c.id DESC,p.id", rs -> {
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

    // Tạo combo và lưu số suất của từng món đi kèm.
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
        insertDishes(id, portions, Map.of());
        if (cover != null) saveCover(id, cover);
    }

    private void insertDishes(long id, Map<Long,Integer> portions, Map<Long,Integer> previous) {
        if (portions.size() < 2) throw new IllegalArgumentException("Chọn ít nhất hai món khác nhau.");
        portions.forEach((product, count) -> {
            if (count < 1 || count > 99 || db.update("""
                INSERT INTO dbo.fitfood_combo_items(combo_id,product_id,portions)
                SELECT ?,id,? FROM dbo.fitfood_products WHERE id=? AND ((active=1 AND stock>0) OR ?<=?)
                """, id, count, product, count, previous.getOrDefault(product, 0)) != 1)
                throw new IllegalArgumentException("Món đã hết hàng, ngừng bán hoặc số phần không hợp lệ.");
        });
        if (find(id).label().length() > 150)
            throw new IllegalArgumentException("Tên combo và danh sách món vượt 150 ký tự trên hóa đơn. Hãy rút ngắn tên hoặc bớt món.");
    }

    private void saveCover(long id, byte[] cover) {
        db.update("UPDATE dbo.fitfood_combos SET cover_image=? WHERE id=?", cover, id);
    }

    // Cập nhật mức giảm, thời gian, hạn mức, trạng thái và các món của combo.
    @Transactional
    public void configure(long id, int percent, LocalDateTime start, LocalDateTime end, int quota,
                          boolean enabled, byte[] cover, boolean removeCover, Map<Long,Integer> portions) {
        if (percent < 0 || percent > 100 || !start.isBefore(end) || quota < 1 || db.update("""
            UPDATE dbo.fitfood_combos SET percent_off=?, starts_at=?, ends_at=?, quota=?, enabled=?
            WHERE id=? AND deleted=0 AND sold<=?
            """, percent,start,end,quota,enabled,id,quota) != 1)
            throw new IllegalArgumentException("Kiểm tra thời gian, mức giảm và tổng số suất. Tổng phải ít nhất bằng số đã bán.");
        var previous = find(id).dishes().stream().collect(Collectors.toMap(Dish::id, Dish::portions));
        if (!previous.equals(portions)) {
            // Preserve the original recipe once per order line for later cancellations.
            db.update("""
                INSERT INTO dbo.fitfood_combo_order_dishes(item_id,product_id,portions)
                SELECT o.id,i.product_id,i.portions FROM dbo.fitfood_order_items o
                JOIN dbo.fitfood_combo_items i ON i.combo_id=o.combo_id
                WHERE o.combo_id=? AND o.combo_returned=0 AND NOT EXISTS
                    (SELECT 1 FROM dbo.fitfood_combo_order_dishes s WHERE s.item_id=o.id)
                """, id);
            db.update("DELETE FROM dbo.fitfood_combo_items WHERE combo_id=?", id);
            insertDishes(id, portions, previous);
        }
        if (cover != null) saveCover(id, cover);
        else if (removeCover) db.update("UPDATE dbo.fitfood_combos SET cover_image=NULL WHERE id=?", id);
    }

    // Called inside checkout. Conditional updates serialize competing purchases.
    // Khi đặt hàng, tăng số combo đã bán và trừ tồn kho từng món.
    public boolean reserve(CartItem item, Map<Long,Integer> neededToppings) {
        int qty = item.getQuantity();
        if (db.update("""
            UPDATE dbo.fitfood_combos SET sold=sold+?
            WHERE id=? AND enabled=1 AND quota-sold>=?
            """, qty,item.getComboId(),qty) != 1) return false;
        Offer offer = find(item.getComboId());
        Selection selection;
        try {
            selection = select(offer, optionIds(item.getComboOptions()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (offer.inWindow(LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))) &&
                Objects.equals(selection.name(), item.getVariantName()) &&
                selection.price().compareTo(item.getUnitPrice()) == 0 && offer.label().equals(item.getComboLabel())) {
            selection.toppings.forEach((id, count) ->
                    neededToppings.merge(id, Math.multiplyExact(count, qty), Math::addExact));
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

    // Khi hủy đơn, giảm số combo đã bán và hoàn kho các món.
    public void release(long orderId) {
        var lines = db.queryForList("""
            UPDATE dbo.fitfood_order_items SET combo_returned=1
            OUTPUT INSERTED.id, INSERTED.combo_id, INSERTED.quantity
            WHERE order_id=? AND combo_id IS NOT NULL AND combo_returned=0
            """, orderId);
        for (var line : lines) {
            Object id = line.get("combo_id"), qty = line.get("quantity");
            db.update("UPDATE dbo.fitfood_combos SET sold=sold-? WHERE id=?",qty,id);
            if (db.update("""
                UPDATE p SET stock=stock+s.portions*? FROM dbo.fitfood_products p
                JOIN dbo.fitfood_combo_order_dishes s ON s.product_id=p.id WHERE s.item_id=?
                """, qty, line.get("id")) > 0) continue;
            db.update("""
                UPDATE p SET stock=stock+i.portions*? FROM dbo.fitfood_products p
                JOIN dbo.fitfood_combo_items i ON i.product_id=p.id WHERE i.combo_id=?
                """,qty,id);
        }
    }
}
