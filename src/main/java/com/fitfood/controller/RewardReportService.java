package com.fitfood.controller;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;

import com.fitfood.controller.RewardFilter.Kind;
import com.fitfood.controller.RewardFilter.Predicate;

@Service
public class RewardReportService {
    public static final int PAGE_SIZE = 20;
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private final JdbcTemplate jdbc;

    public RewardReportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Event(
            long id,
            long member,
            Long orderId,
            Kind kind,
            long points,
            LocalDateTime timestamp) {

        public String time() {
            return TIMESTAMP.format(timestamp);
        }

        public String reference() {
            if (orderId != null) {
                return "Đơn #" + orderId;
            }
            return switch (kind) {
                case RETURN, VOUCHER -> "Voucher #" + id;
                default -> "Điều chỉnh #" + id;
            };
        }
    }

    public record Totals(
            long count,
            long people,
            long incoming,
            long outgoing,
            long earned,
            long exchanged,
            long refunded,
            long adjusted) {
        public long net() {
            return incoming - outgoing;
        }

        public long pages() {
            return count == 0 ? 0 : 1 + (count - 1) / PAGE_SIZE;
        }
    }

    public record Period(LocalDate start, long incoming, long outgoing) {
        public String label(boolean daily) {
            return start.format(DateTimeFormatter.ofPattern(daily ? "dd/MM" : "MM/yyyy"));
        }

        public long net() {
            return incoming - outgoing;
        }
    }

    public record Bar(Period period, int positive, int negative) {
    }

    public record Breakdown(Kind type, long count, long net) {
    }

    public record Report(
            Totals totals,
            List<Bar> bars,
            List<Breakdown> breakdown,
            List<Event> events,
            boolean more) {
    }

    private static final String FLOW = """
            COALESCE(SUM(CASE WHEN points > 0 THEN points ELSE 0 END), 0) AS incoming,
            COALESCE(SUM(CASE WHEN points < 0 THEN -points ELSE 0 END), 0) AS outgoing
            """;

    private static final String EVENTS = """
            SELECT id, user_id, order_id, kind, points, created_at
              FROM dbo.fitfood_point_events
             WHERE %s
             ORDER BY %s
            """;

    private Totals totals(Predicate scope) {
        String query = """
                SELECT COUNT_BIG(*) AS event_count,
                       COUNT_BIG(DISTINCT user_id) AS people,
                       %s,
                       COALESCE(SUM(CASE WHEN kind = 'EARN' THEN points END), 0) AS earned,
                       COALESCE(SUM(CASE WHEN kind IN ('REDEEM','VOUCHER')
                                         THEN -points END), 0) AS exchanged,
                       COALESCE(SUM(CASE WHEN kind IN ('REFUND','RETURN')
                                         THEN points END), 0) AS refunded,
                       COALESCE(SUM(CASE WHEN kind = 'ADJUST' THEN points END), 0) AS adjusted
                  FROM dbo.fitfood_point_events
                 WHERE %s
                """.formatted(FLOW, scope.sql());
        return jdbc.queryForObject(query, (rs, row) -> new Totals(
                rs.getLong("event_count"),
                rs.getLong("people"),
                rs.getLong("incoming"),
                rs.getLong("outgoing"),
                rs.getLong("earned"),
                rs.getLong("exchanged"),
                rs.getLong("refunded"),
                rs.getLong("adjusted")), scope.arguments());
    }

    private List<Breakdown> breakdown(Predicate scope) {
        return jdbc.query("""
                SELECT kind, COUNT_BIG(*) AS event_count, SUM(points) AS net
                  FROM dbo.fitfood_point_events
                 WHERE %s
                 GROUP BY kind
                 ORDER BY event_count DESC, kind
                """.formatted(scope.sql()),
                (rs, row) -> new Breakdown(
                        Kind.valueOf(rs.getString("kind")),
                        rs.getLong("event_count"),
                        rs.getLong("net")),
                scope.arguments());
    }

    private List<Bar> chart(Predicate scope, boolean daily) {
        String bucket = daily
                ? "CAST(created_at AS date)"
                : "DATEFROMPARTS(YEAR(created_at), MONTH(created_at), 1)";
        String query = """
                SELECT TOP (%d) %s AS bucket, %s
                  FROM dbo.fitfood_point_events
                 WHERE %s
                 GROUP BY %s
                 ORDER BY bucket DESC
                """.formatted(daily ? 31 : 12, bucket, FLOW, scope.sql(), bucket);
        List<Period> periods = jdbc.query(query,
                (rs, row) -> new Period(
                        rs.getDate("bucket").toLocalDate(),
                        rs.getLong("incoming"),
                        rs.getLong("outgoing")),
                scope.arguments());
        Collections.reverse(periods);
        return scale(periods);
    }

    static List<Bar> scale(List<Period> periods) {
        long peak = periods.stream()
                .mapToLong(period -> Math.max(period.incoming(), period.outgoing()))
                .max().orElse(0);
        return periods.stream()
                .map(period -> new Bar(period,
                        percent(period.incoming(), peak),
                        percent(period.outgoing(), peak)))
                .toList();
    }

    private static int percent(long amount, long peak) {
        if (amount <= 0 || peak <= 0) {
            return 0;
        }
        return Math.max(1, (int) Math.round(100.0 * amount / peak));
    }

    private static Event event(ResultSet rs) throws SQLException {
        return new Event(
                rs.getLong("id"),
                rs.getLong("user_id"),
                rs.getObject("order_id", Long.class),
                Kind.valueOf(rs.getString("kind")),
                rs.getLong("points"),
                rs.getTimestamp("created_at").toLocalDateTime());
    }

    private List<Event> entries(Predicate scope, RewardFilter filter) {
        var args = new ArrayList<>(scope.params());
        args.add((long) filter.page() * PAGE_SIZE);
        args.add(PAGE_SIZE);
        return jdbc.query(EVENTS.formatted(scope.sql(), filter.ordering()) +
                        " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",
                (rs, row) -> event(rs), args.toArray());
    }

    public Report report(Long memberId, RewardFilter filter) {
        Predicate scope = filter.where(memberId);
        Totals totals = totals(scope);
        if (totals.count() == 0) {
            return new Report(totals, List.of(), List.of(), List.of(), false);
        }
        return new Report(
                totals,
                chart(scope, filter.daily()),
                breakdown(scope),
                entries(scope, filter),
                filter.page() + 1L < totals.pages());
    }

    // Only fixed labels, generated timestamps and numeric identifiers go into the CSV.
    static void writeEvent(Writer out, Event event, boolean admin) throws IOException {
        if (admin) {
            out.write(event.member() + ",");
        }
        out.write(event.time());
        out.write(",");
        out.write(event.kind().label);
        out.write(",");
        out.write(event.reference());
        out.write(",");
        out.write(Long.toString(event.points()));
        out.write("\r\n");
    }

    public void export(Long memberId, RewardFilter filter, Writer out) throws IOException {
        Predicate scope = filter.where(memberId);
        out.write('\ufeff');
        if (memberId == null) {
            out.write("Mã khách hàng,");
        }
        out.write("Thời gian,Loại giao dịch,Tham chiếu,Điểm\r\n");
        String query = EVENTS.formatted(scope.sql(), filter.ordering());
        try {
            jdbc.query(query, (RowCallbackHandler) rs -> {
                try {
                    writeEvent(out, event(rs), memberId == null);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }, scope.arguments());
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }
}
