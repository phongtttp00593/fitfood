package com.fitfood.controller;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

public record RewardFilter(
        LocalDate from,
        LocalDate to,
        Kind kind,
        Long orderId,
        Direction direction,
        boolean oldest,
        int page) {

    public enum Kind {
        EARN("Tích từ đơn hàng"),
        REDEEM("Đổi điểm trực tiếp"),
        REFUND("Hoàn điểm đơn hủy"),
        ADJUST("Điều chỉnh"),
        VOUCHER("Đổi voucher"),
        RETURN("Trả voucher");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public enum Direction {
        IN("Điểm vào"),
        OUT("Điểm ra");

        public final String label;

        Direction(String label) {
            this.label = label;
        }
    }

    public RewardFilter {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("Ngày kết thúc phải từ ngày bắt đầu trở đi.");
        }
        if (!supported(from) || !supported(to)) {
            throw new IllegalArgumentException("Năm cần nằm trong khoảng 1900 đến 9998.");
        }
        if (orderId != null && orderId < 1) {
            throw new IllegalArgumentException("Mã đơn phải là số nguyên dương.");
        }
        page = Math.max(0, page);
    }

    private static boolean supported(LocalDate date) {
        return date == null || date.getYear() >= 1900 && date.getYear() < 9999;
    }

    public static RewardFilter all() {
        return new RewardFilter(null, null, null, null, null, false, 0);
    }

    public boolean filtered() {
        return from != null || to != null || kind != null
                || orderId != null || direction != null;
    }

    public boolean daily() {
        return from != null && to != null && ChronoUnit.DAYS.between(from, to) < 31;
    }

    public String ordering() {
        return oldest
                ? "created_at ASC, kind ASC, id ASC"
                : "created_at DESC, kind DESC, id DESC";
    }

    public record Predicate(String sql, List<Object> params) {
        public Object[] arguments() {
            return params.toArray();
        }
    }

    // An absent member is permitted only in the administrator report.
    Predicate where(Long member) {
        var clauses = new ArrayList<String>();
        var params = new ArrayList<Object>();
        if (member == null) {
            clauses.add("user_id IN (SELECT id FROM dbo.fitfood_users WHERE role = 'USER')");
        } else {
            clauses.add("user_id = ?");
            params.add(member);
        }
        if (from != null) {
            clauses.add("created_at >= ?");
            params.add(java.sql.Date.valueOf(from));
        }
        if (to != null) {
            clauses.add("created_at < ?");
            params.add(java.sql.Date.valueOf(to.plusDays(1)));
        }
        if (kind != null) {
            clauses.add("kind = ?");
            params.add(kind.name());
        }
        if (orderId != null) {
            clauses.add("order_id = ?");
            params.add(orderId);
        }
        if (direction != null) {
            clauses.add(direction == Direction.IN ? "points > 0" : "points < 0");
        }
        return new Predicate(String.join(" AND ", clauses), List.copyOf(params));
    }
}
