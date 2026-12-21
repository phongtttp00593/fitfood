package com.fitfood.controller;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * The catalogue sets the terms for new exchanges. A purchased voucher
 * keeps its original terms even if an offer is retired or repriced.
 */
public enum RewardVoucher {
    // Mỗi loại voucher gồm tên, hạng tối thiểu, điểm cần đổi, tiền giảm và giá trị đơn tối thiểu.
    STARTER("Bữa sáng", RewardTier.BRONZE, 9, 10_000, 60_000),
    LUNCH("Bữa trưa", RewardTier.BRONZE, 18, 20_000, 120_000),
    SILVER("Ưu đãi Bạc", RewardTier.SILVER, 25, 30_000, 150_000),
    GOLD("Ưu đãi Vàng", RewardTier.GOLD, 40, 50_000, 220_000),
    DIAMOND("Ưu đãi Kim cương", RewardTier.DIAMOND, 75, 100_000, 400_000);

    public final String title;
    public final RewardTier tier;
    public final int cost;
    public final long amount;
    public final long minimum;

    RewardVoucher(String title, RewardTier tier, int cost, long amount, long minimum) {
        this.title = title;
        this.tier = tier;
        this.cost = cost;
        this.amount = amount;
        this.minimum = minimum;
    }

    public record Offer(
            RewardVoucher voucher,
            boolean unlocked,
            long missing,
            UUID requestId) {
        public boolean available() {
            return unlocked && missing == 0;
        }
    }

    public static List<Offer> catalogue(RewardTier tier, long balance) {
        return Arrays.stream(values())
                .map(item -> new Offer(
                        item,
                        tier.includes(item.tier),
                        Math.max(0, item.cost - balance),
                        UUID.randomUUID()))
                .toList();
    }

    public void check(RewardTier current, long balance) {
        if (!current.includes(tier)) {
            throw new IllegalArgumentException("Bạn chưa đạt hạng " + tier.label + ".");
        }
        if (balance < cost) {
            throw new IllegalArgumentException("Bạn chưa đủ điểm để đổi voucher này.");
        }
    }

    public static boolean conflictsWithPromotion(Long ticket, String code) {
        return ticket != null && code != null && !code.isBlank();
    }

    public record Ticket(
            long id,
            String title,
            long cost,
            long amount,
            long minimum,
            String issued,
            Long orderId,
            boolean returned) {

        public boolean ready() {
            return orderId == null && !returned;
        }

        public BigDecimal discount(BigDecimal remaining) {
            if (!ready()) {
                throw new IllegalArgumentException("Voucher không còn khả dụng.");
            }
            if (remaining.compareTo(BigDecimal.valueOf(minimum)) < 0) {
                throw new IllegalArgumentException(
                        "Tiền món chưa đạt mức tối thiểu của voucher.");
            }
            return BigDecimal.valueOf(amount);
        }
    }
}
