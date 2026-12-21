package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

/**
 * Rank depends only on points earned from completed purchases.
 * Spending a balance or receiving a manual correction never changes rank.
 */
public enum RewardTier {
    BRONZE("Đồng", 0, "Đổi điểm trực tiếp và mở ưu đãi Đồng"),
    SILVER("Bạc", 100, "Mở thêm ưu đãi Bạc"),
    GOLD("Vàng", 300, "Mở thêm ưu đãi Vàng"),
    DIAMOND("Kim cương", 600, "Mở toàn bộ ưu đãi thành viên");

    public final String label;
    public final long threshold;
    public final String benefit;

    RewardTier(String label, long threshold, String benefit) {
        this.label = label;
        this.threshold = threshold;
        this.benefit = benefit;
    }

    // Xác định hạng dựa trên tổng điểm tích lũy.
    public static RewardTier of(long lifetime) {
        if (lifetime < 0) {
            throw new IllegalArgumentException("Điểm tích lũy không thể âm.");
        }
        RewardTier result = BRONZE;
        for (RewardTier tier : values()) {
            if (lifetime < tier.threshold) {
                break;
            }
            result = tier;
        }
        return result;
    }

    // Kiểm tra hạng hiện tại có đủ để đổi voucher hay không.
    public boolean includes(RewardTier required) {
        return threshold >= required.threshold;
    }

    public RewardTier next() {
        int index = ordinal() + 1;
        return index < values().length ? values()[index] : null;
    }

    public record Milestone(
            RewardTier tier,
            boolean current,
            boolean unlocked,
            long missing) {
    }

    public record Progress(
            long earned,
            RewardTier current,
            RewardTier next,
            long missing,
            int percent,
            List<Milestone> milestones) {

        public BigDecimal remainingFoodValue() {
            return BigDecimal.valueOf(missing)
                    .multiply(BigDecimal.valueOf(10_000));
        }
    }

    // Tính tiến độ từ hạng hiện tại đến mốc tiếp theo.
    public static Progress progress(long earned) {
        RewardTier current = of(earned);
        RewardTier next = current.next();
        long missing = next == null ? 0 : next.threshold - earned;
        int percent = next == null ? 100 :
                (int) ((earned - current.threshold) * 100 /
                        (next.threshold - current.threshold));

        List<Milestone> steps = Arrays.stream(values())
                .map(tier -> new Milestone(
                        tier,
                        tier == current,
                        current.includes(tier),
                        Math.max(0, tier.threshold - earned)))
                .toList();
        return new Progress(earned, current, next, missing, percent, steps);
    }
}
