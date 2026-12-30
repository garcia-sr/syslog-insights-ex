package org.opennms.plugins.sysloginsightsex.export;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.opennms.plugins.sysloginsightsex.model.Report;

/** Lays a report out as sheets of typed cells; CSV and Excel both render from this. */
public final class ReportTables {

    public enum Kind { TEXT, WRAP, NUMBER, PERCENT, DATE }

    public record Cell(Object value, Kind kind) {
        static Cell text(String s) { return new Cell(s == null ? "" : s, Kind.TEXT); }
        static Cell wrap(String s) { return new Cell(s == null ? "" : s, Kind.WRAP); }
        static Cell number(long n) { return new Cell(n, Kind.NUMBER); }
        static Cell percent(double p) { return new Cell(p / 100.0, Kind.PERCENT); }
        static Cell date(long epochMs) { return new Cell(epochMs, Kind.DATE); }
    }

    /**
     * @param widths column widths in Excel character units
     */
    public record Sheet(String name, List<String> headers, List<List<Cell>> rows, int[] widths, boolean freezeHeader) {
    }

    private ReportTables() {
    }

    public static Sheet topMessages(Report r) {
        final boolean pattern = r.grouping() == Report.Grouping.PATTERN;
        final List<String> headers = List.of("Rank", pattern ? "Message pattern" : "Message", "Example message",
                "Example process", "Example facility", "Example severity", "Events", "% of all syslog events", "Distinct messages", "Nodes", "Severities", "Facilities",
                "Other UEIs", "First seen", "Last seen", "Top nodes");
        final List<List<Cell>> rows = new ArrayList<>();
        for (Report.Group g : r.groups()) {
            rows.add(List.of(
                    Cell.number(g.rank()),
                    Cell.wrap(g.key()),
                    Cell.wrap(g.sample()),
                    Cell.text(g.example() == null ? null : g.example().process()),
                    Cell.text(g.example() == null ? null : g.example().facility()),
                    Cell.text(g.example() == null ? null : g.example().severity()),
                    Cell.number(g.count()),
                    Cell.percent(g.percent()),
                    Cell.number(g.variants()),
                    Cell.number(g.sources()),
                    Cell.text(joinCounts(g.severities())),
                    Cell.text(joinCounts(g.facilities())),
                    Cell.text(joinCounts(g.otherUeis())),
                    Cell.date(g.firstSeen()),
                    Cell.date(g.lastSeen()),
                    Cell.text(g.topSources().stream()
                            .map(s -> s.displayName() + " (" + s.count() + ")")
                            .collect(Collectors.joining(", ")))));
        }
        return new Sheet("Top messages", headers, rows,
                new int[]{6, 60, 60, 18, 14, 14, 10, 12, 10, 8, 28, 22, 22, 20, 20, 40}, true);
    }

    public static Sheet byNode(Report r) {
        final List<String> headers = new ArrayList<>();
        headers.add("Rank");
        headers.add(r.grouping() == Report.Grouping.PATTERN ? "Message pattern" : "Message");
        for (Report.Source s : r.sourceColumns()) {
            headers.add(s.displayName());
        }
        headers.add("Other nodes");
        final List<List<Cell>> rows = new ArrayList<>();
        for (Report.Group g : r.groups()) {
            final List<Cell> row = new ArrayList<>();
            row.add(Cell.number(g.rank()));
            row.add(Cell.wrap(g.key()));
            long shown = 0;
            for (long c : g.sourceCounts()) {
                row.add(Cell.number(c));
                shown += c;
            }
            row.add(Cell.number(g.count() - shown));
            rows.add(row);
        }
        final int[] widths = new int[headers.size()];
        widths[0] = 6;
        widths[1] = 60;
        for (int i = 2; i < widths.length; i++) {
            widths[i] = Math.max(10, Math.min(24, headers.get(i).length() + 2));
        }
        return new Sheet("By node", headers, rows, widths, true);
    }

    public static Sheet overTime(Report r, ZoneId zone) {
        final DateTimeFormatter fmt = DateTimeFormatter.ofPattern(r.bucketSeconds() >= 86400 ? "yyyy-MM-dd" : "yyyy-MM-dd HH:mm").withZone(zone);
        final List<String> headers = new ArrayList<>();
        headers.add("Rank");
        headers.add(r.grouping() == Report.Grouping.PATTERN ? "Message pattern" : "Message");
        for (Long start : r.bucketStarts()) {
            headers.add(fmt.format(Instant.ofEpochMilli(start)));
        }
        final List<List<Cell>> rows = new ArrayList<>();
        for (Report.Group g : r.groups()) {
            final List<Cell> row = new ArrayList<>();
            row.add(Cell.number(g.rank()));
            row.add(Cell.wrap(g.key()));
            for (long c : g.series()) {
                row.add(Cell.number(c));
            }
            rows.add(row);
        }
        final int[] widths = new int[headers.size()];
        widths[0] = 6;
        widths[1] = 60;
        for (int i = 2; i < widths.length; i++) {
            widths[i] = 17;
        }
        return new Sheet("Over time", headers, rows, widths, true);
    }

    public static Sheet summary(Report r, ZoneId zone) {
        final List<List<Cell>> rows = new ArrayList<>();
        rows.add(List.of(Cell.text("Time range"), Cell.text(describeRange(r.rangeKey()))));
        rows.add(List.of(Cell.text("From"), Cell.date(r.from().toEpochMilli())));
        rows.add(List.of(Cell.text("To"), Cell.date(r.to().toEpochMilli())));
        rows.add(List.of(Cell.text("Time zone"), Cell.text(zone.getId())));
        rows.add(List.of(Cell.text("Events included"), Cell.text(r.scope() == Report.Scope.GENERIC
                ? "Generic syslogd events (uei.opennms.org/syslogd/<facility>/<severity>)"
                : "All events from syslogd, including ones matched by syslogd-configuration rules")));
        rows.add(List.of(Cell.text("Grouping"), Cell.text(r.grouping() == Report.Grouping.PATTERN
                ? "Similar messages (IPs, interfaces, numbers and timestamps replaced by placeholders)"
                : "Exact message text")));
        rows.add(List.of(Cell.text("Syslog events"), Cell.number(r.totalEvents())));
        rows.add(List.of(Cell.text("Distinct messages"), Cell.number(r.distinctMessages())));
        rows.add(List.of(Cell.text(r.grouping() == Report.Grouping.PATTERN ? "Message patterns" : "Message groups"), Cell.number(r.groupCount())));
        rows.add(List.of(Cell.text("Sending nodes"), Cell.number(r.sourceCount())));
        rows.add(List.of(Cell.text("Rows shown"), Cell.number(r.groups().size())));
        rows.add(List.of(Cell.text("Share of events in rows shown"),
                Cell.percent(r.totalEvents() == 0 ? 0 : 100.0 * r.eventsInTopGroups() / r.totalEvents())));
        rows.add(List.of(Cell.text("Generated"), Cell.date(r.generatedAt().toEpochMilli())));
        if (r.truncated()) {
            rows.add(List.of(Cell.text("WARNING"), Cell.wrap("Partial result: the query reached the safety limit of "
                    + r.maxRows() + " rows. Choose a shorter time range for complete numbers.")));
        }
        return new Sheet("Summary", List.of("Setting", "Value"), rows, new int[]{30, 90}, false);
    }

    static String describeRange(String key) {
        return switch (key) {
            case "1h" -> "Last hour";
            case "24h" -> "Last 24 hours";
            case "7d" -> "Last 7 days";
            case "30d" -> "Last 30 days";
            case "all" -> "Everything stored";
            default -> "Custom";
        };
    }

    private static String joinCounts(Map<String, Long> counts) {
        return counts.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue())
                .collect(Collectors.joining(", "));
    }
}
