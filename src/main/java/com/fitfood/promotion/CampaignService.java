package com.fitfood.promotion;

import com.fitfood.category.CartItem;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.Duration;
import java.time.ZoneId;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
public class CampaignService {
    private final JdbcTemplate db;
    public CampaignService(JdbcTemplate db) { this.db = db; }

    @PostConstruct
    void initialize() {
        db.execute("""
            IF OBJECT_ID('dbo.fitfood_campaigns','U') IS NULL
            CREATE TABLE dbo.fitfood_campaigns (
                id bigint IDENTITY PRIMARY KEY, title nvarchar(120) NOT NULL,
                percent_off int NOT NULL CHECK(percent_off BETWEEN 1 AND 99),
                starts_at datetime2 NOT NULL, ends_at datetime2 NOT NULL,
                flash bit NOT NULL, enabled bit NOT NULL DEFAULT 1,
                by_category bit NOT NULL, CHECK(starts_at < ends_at))
            """);
        db.execute("""
            IF OBJECT_ID('dbo.fitfood_campaign_targets','U') IS NULL
            CREATE TABLE dbo.fitfood_campaign_targets (
                campaign_id bigint REFERENCES dbo.fitfood_campaigns(id) ON DELETE CASCADE,
                target_id bigint NOT NULL, PRIMARY KEY(campaign_id,target_id))
            """);
    }

    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public record Deal(String title, int percent, boolean flash, long endMillis, BigDecimal original) {
        public BigDecimal price() {
            return original.multiply(BigDecimal.valueOf(100 - percent)).movePointLeft(2)
                    .setScale(0, RoundingMode.HALF_UP).max(BigDecimal.ONE);
        }
        public BigDecimal apply(BigDecimal unit) {
            return unit.subtract(original.subtract(price())).max(BigDecimal.ZERO);
        }
    }

    public Map<Long, Deal> active() {
        var result = new HashMap<Long, Deal>();
        var now = LocalDateTime.now(ZONE);
        db.query("""
            SELECT p.id, p.price, c.title, c.percent_off, c.flash, c.ends_at
            FROM dbo.fitfood_campaigns c
            JOIN dbo.fitfood_campaign_targets t ON t.campaign_id=c.id
            JOIN dbo.fitfood_products p ON (c.by_category=0 AND p.id=t.target_id)
                OR (c.by_category=1 AND p.category_id=t.target_id)
            LEFT JOIN dbo.fitfood_inventory i ON i.product_id=p.id
            WHERE c.enabled=1 AND c.starts_at<=? AND c.ends_at>? AND p.active=1 AND p.price>0
              AND COALESCE(p.stock,0)-COALESCE(i.reserved_quantity,0)>0
            ORDER BY c.percent_off DESC, c.flash DESC, c.id DESC
            """, rs -> {
                result.putIfAbsent(rs.getLong("id"), new Deal(rs.getString("title"),
                        rs.getInt("percent_off"), rs.getBoolean("flash"),
                        rs.getTimestamp("ends_at").toLocalDateTime().atZone(ZONE).toInstant().toEpochMilli(),
                        rs.getBigDecimal("price")));
            }, now, now);
        return result;
    }

    public void priceItems(Collection<CartItem> items) {
        if (items == null || items.isEmpty()) return;
        var deals = active();
        for (var item : items) {
            boolean regular = item.getProduct() != null && item.getComboId() == null && item.getMealPlanName() == null;
            item.setDeal(regular ? deals.get(item.getProduct().getId()) : null);
        }
    }

    public record Campaign(long id, String title, int percent, LocalDateTime start, LocalDateTime end,
                           boolean flash, boolean enabled, boolean category, List<Long> targets) {
        public String status() {
            var now = LocalDateTime.now(ZONE);
            if (!now.isBefore(end)) return "Đã kết thúc";
            if (!enabled) return "Tạm dừng";
            return now.isBefore(start) ? "Sắp diễn ra" : "Đang diễn ra";
        }
    }

    public List<Campaign> list() {
        var targets = new HashMap<Long,List<Long>>();
        db.query("SELECT campaign_id,target_id FROM dbo.fitfood_campaign_targets", rs -> {
            targets.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
        });
        return db.query("""
            SELECT * FROM dbo.fitfood_campaigns
            ORDER BY CASE WHEN ends_at<=? THEN 2 WHEN enabled=0 THEN 1 ELSE 0 END, id DESC
            """, (rs,n) -> new Campaign(rs.getLong("id"), rs.getString("title"), rs.getInt("percent_off"),
                rs.getTimestamp("starts_at").toLocalDateTime(), rs.getTimestamp("ends_at").toLocalDateTime(),
                rs.getBoolean("flash"), rs.getBoolean("enabled"), rs.getBoolean("by_category"),
                targets.getOrDefault(rs.getLong("id"), List.of())), LocalDateTime.now(ZONE));
    }

    public record Target(long id, String name, int remaining) {
        public Target(long id, String name) { this(id, name, 0); }
        public boolean available() { return remaining > 0; }
    }
    public List<Target> options(boolean category) {
        if (category) return db.query("SELECT id,name FROM dbo.fitfood_categories ORDER BY name",
                (rs,n) -> new Target(rs.getLong(1),rs.getString(2)));
        return db.query("""
            SELECT p.id, p.name, CASE WHEN COALESCE(p.stock,0)-COALESCE(i.reserved_quantity,0)>0
                THEN COALESCE(p.stock,0)-COALESCE(i.reserved_quantity,0) ELSE 0 END AS remaining
            FROM dbo.fitfood_products p LEFT JOIN dbo.fitfood_inventory i ON i.product_id=p.id
            ORDER BY p.name
            """, (rs,n) -> new Target(rs.getLong("id"),rs.getString("name"),rs.getInt("remaining")));
    }

    public Map<Long, String> currentCampaignStatuses(Long excludedCampaignId) {
        var statuses = new HashMap<Long, String>();
        var now = LocalDateTime.now(ZONE);
        db.query("""
            SELECT p.id, c.flash FROM dbo.fitfood_campaigns c
            JOIN dbo.fitfood_campaign_targets t ON t.campaign_id=c.id
            JOIN dbo.fitfood_products p ON (c.by_category=0 AND p.id=t.target_id)
                OR (c.by_category=1 AND p.category_id=t.target_id)
            WHERE c.enabled=1 AND c.starts_at<=? AND c.ends_at>? AND c.id<>?
            ORDER BY c.flash DESC
            """, rs -> { statuses.putIfAbsent(rs.getLong("id"),
                    rs.getBoolean("flash") ? "Đang flash sale" : "Đang sale"); },
                now, now, excludedCampaignId == null ? 0L : excludedCampaignId);
        return statuses;
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void save(Long id, String title, int percent, LocalDateTime start, LocalDateTime end,
                     boolean flash, boolean category, Set<Long> targets) {
        if (title.isBlank() || title.length()>120 || percent<1 || percent>99 || !end.isAfter(start))
            throw new IllegalArgumentException("Kiểm tra tên, mức giảm và thời gian kết thúc đợt.");
        checkFlashDuration(flash, start, end);
        if (targets == null || targets.isEmpty() ||
                !options(category).stream().map(Target::id).toList().containsAll(targets))
            throw new IllegalArgumentException("Hãy chọn ít nhất một món hoặc danh mục hợp lệ.");
        if (!category && options(false).stream()
                .anyMatch(target -> targets.contains(target.id()) && !target.available()))
            throw new IllegalArgumentException("Không thể thêm món đã hết hàng vào đợt khuyến mãi. Vui lòng chọn lại.");
        checkConflicts(id, category, targets, start, end);
        if (id == null) {
            id = db.queryForObject("""
                INSERT dbo.fitfood_campaigns(title,percent_off,starts_at,ends_at,flash,by_category)
                OUTPUT inserted.id VALUES (?,?,?,?,?,?)
                """, Long.class, title.strip(),percent,start,end,flash,category);
        } else {
            if (db.update("""
                UPDATE dbo.fitfood_campaigns SET title=?,percent_off=?,starts_at=?,ends_at=?,flash=?,by_category=?
                WHERE id=?
                """,title.strip(),percent,start,end,flash,category,id)==0)
                throw new IllegalArgumentException("Đợt khuyến mãi không còn tồn tại.");
            db.update("DELETE FROM dbo.fitfood_campaign_targets WHERE campaign_id=?", id);
        }
        for (long target : targets)
            db.update("INSERT dbo.fitfood_campaign_targets(campaign_id,target_id) VALUES (?,?)",id,target);
    }

    private void checkFlashDuration(boolean flash, LocalDateTime start, LocalDateTime end) {
        if (flash && Duration.between(start, end).compareTo(Duration.ofHours(1)) > 0)
            throw new IllegalArgumentException("Flash Sale chỉ được kéo dài tối đa 1 tiếng.");
    }

    private void checkConflicts(Long id, boolean category, Collection<Long> targets,
                                LocalDateTime start, LocalDateTime end) {
        for (long target : targets) {
            Integer conflicts = db.queryForObject("""
                SELECT COUNT(*) FROM dbo.fitfood_products p
                JOIN dbo.fitfood_campaign_targets t ON 1=1
                JOIN dbo.fitfood_campaigns c ON c.id=t.campaign_id
                WHERE ((c.by_category=0 AND t.target_id=p.id)
                    OR (c.by_category=1 AND t.target_id=p.category_id))
                  AND ((?=0 AND p.id=?) OR (?=1 AND p.category_id=?))
                  AND c.enabled=1 AND c.starts_at<? AND c.ends_at>?
                  AND c.id<>?
                """, Integer.class, category, target, category, target, end, start, id == null ? 0L : id);
            if (conflicts != null && conflicts > 0)
                throw new IllegalArgumentException("Món đã thuộc một đợt sale hoặc flash sale khác trong khoảng thời gian này. Vui lòng chọn lại món, danh mục hoặc thời gian.");
        }
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void toggle(long id) {
        var campaign = list().stream().filter(c -> c.id() == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Đợt khuyến mãi không còn tồn tại."));
        if (!campaign.enabled()) {
            checkFlashDuration(campaign.flash(), campaign.start(), campaign.end());
            checkConflicts(id, campaign.category(), campaign.targets(), campaign.start(), campaign.end());
        }
        db.update("UPDATE dbo.fitfood_campaigns SET enabled=1-enabled WHERE id=?",id);
    }
}
