package org.opennms.plugins.sysloginsightsex.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Groups a {@link Snapshot} by pattern or exact message and keeps the top N groups. */
public final class ReportBuilder {

    /** Columns in the message-by-node heatmap and the "By node" export sheet. */
    static final int SOURCE_COLUMNS = 15;
    private static final int TOP_SOURCES_PER_GROUP = 5;

    private ReportBuilder() {
    }

    public static Report build(Snapshot snap, String rangeKey, Report.Grouping grouping, Report.Scope scope,
                               int limit, int maxRows, boolean cached) {
        // 1. Map every distinct message to its group.
        final int[] groupOfMessage;
        final List<String> groupKeys;
        if (grouping == Report.Grouping.PATTERN) {
            groupOfMessage = snap.patternOfMessage();
            groupKeys = snap.patterns();
        } else {
            groupOfMessage = IntStream.range(0, snap.messageCount()).toArray();
            groupKeys = IntStream.range(0, snap.messageCount()).mapToObj(snap::message).collect(Collectors.toList());
        }
        final int groupCount = groupKeys.size();

        // 2. Totals per group, plus per-message totals to choose each group's sample message.
        final long[] count = new long[groupCount];
        final long[] first = new long[groupCount];
        final long[] last = new long[groupCount];
        Arrays.fill(first, Long.MAX_VALUE);
        final long[] messageCount = new long[snap.messageCount()];
        final long[] messageExample = new long[snap.messageCount()];
        Arrays.fill(messageExample, Long.MAX_VALUE);
        long total = 0;
        for (int r = 0; r < snap.size(); r++) {
            final int msg = snap.rowMessage(r);
            final int g = groupOfMessage[msg];
            final long c = snap.rowCount(r);
            count[g] += c;
            messageCount[msg] += c;
            messageExample[msg] = Math.min(messageExample[msg], snap.rowExample(r));
            first[g] = Math.min(first[g], snap.rowFirst(r));
            last[g] = Math.max(last[g], snap.rowLast(r));
            total += c;
        }
        final int[] variants = new int[groupCount];
        final int[] sampleOf = new int[groupCount];
        Arrays.fill(sampleOf, -1);
        for (int msg = 0; msg < messageCount.length; msg++) {
            final int g = groupOfMessage[msg];
            variants[g]++;
            if (sampleOf[g] < 0 || messageCount[msg] > messageCount[sampleOf[g]]) {
                sampleOf[g] = msg;
            }
        }

        // 3. Rank groups by event count and keep the top N.
        final int[] top = IntStream.range(0, groupCount)
                .boxed()
                .sorted(Comparator.<Integer>comparingLong(g -> count[g]).reversed().thenComparing(groupKeys::get))
                .limit(Math.max(1, limit))
                .mapToInt(Integer::intValue)
                .toArray();
        final int[] slotOfGroup = new int[groupCount];
        Arrays.fill(slotOfGroup, -1);
        for (int i = 0; i < top.length; i++) {
            slotOfGroup[top[i]] = i;
        }

        // 4. Details (UEIs, senders, time series) only for the groups being shown.
        final int buckets = snap.bucketCount();
        final List<Map<Integer, Long>> ueiCounts = new ArrayList<>();
        final List<Map<Integer, Long>> sourceCounts = new ArrayList<>();
        final long[][] series = new long[top.length][buckets];
        for (int i = 0; i < top.length; i++) {
            ueiCounts.add(new HashMap<>());
            sourceCounts.add(new HashMap<>());
        }
        final Map<Integer, Long> sourceTotalsInTop = new HashMap<>();
        long eventsInTop = 0;
        for (int r = 0; r < snap.size(); r++) {
            final int slot = slotOfGroup[groupOfMessage[snap.rowMessage(r)]];
            if (slot < 0) {
                continue;
            }
            final long c = snap.rowCount(r);
            eventsInTop += c;
            ueiCounts.get(slot).merge(snap.rowUei(r), c, Long::sum);
            sourceCounts.get(slot).merge(snap.rowSource(r), c, Long::sum);
            sourceTotalsInTop.merge(snap.rowSource(r), c, Long::sum);
            series[slot][snap.rowBucket(r)] += c;
        }

        final List<Integer> columnSources = topKeys(sourceTotalsInTop, SOURCE_COLUMNS);
        final List<Report.Source> columns = columnSources.stream()
                .map(id -> toSource(snap, id, sourceTotalsInTop.get(id)))
                .collect(Collectors.toList());

        final List<Report.Group> groups = new ArrayList<>(top.length);
        for (int i = 0; i < top.length; i++) {
            final int g = top[i];
            final Map<Integer, Long> bySource = sourceCounts.get(i);
            final long[] perColumn = new long[columnSources.size()];
            for (int c = 0; c < perColumn.length; c++) {
                perColumn[c] = bySource.getOrDefault(columnSources.get(c), 0L);
            }
            final List<Report.Source> topSources = topKeys(bySource, TOP_SOURCES_PER_GROUP).stream()
                    .map(id -> toSource(snap, id, bySource.get(id)))
                    .collect(Collectors.toList());

            final Map<String, Long> severities = new HashMap<>();
            final Map<String, Long> facilities = new HashMap<>();
            final Map<String, Long> other = new HashMap<>();
            ueiCounts.get(i).forEach((ueiId, c) -> {
                final String uei = snap.uei(ueiId);
                final String severity = SyslogUeis.severityOf(uei);
                if (severity == null) {
                    other.merge(uei, c, Long::sum);
                } else {
                    severities.merge(severity, c, Long::sum);
                    facilities.merge(SyslogUeis.facilityOf(uei), c, Long::sum);
                }
            });

            groups.add(new Report.Group(
                    i + 1,
                    groupKeys.get(g),
                    snap.message(sampleOf[g]),
                    messageExample[sampleOf[g]],
                    snap.example(messageExample[sampleOf[g]]),
                    count[g],
                    total == 0 ? 0 : (100.0 * count[g]) / total,
                    variants[g],
                    bySource.size(),
                    first[g],
                    last[g],
                    sortBySeverity(severities),
                    sortByCount(facilities),
                    sortByCount(other),
                    series[i],
                    perColumn,
                    topSources));
        }

        final List<Long> bucketStarts = new ArrayList<>(buckets);
        for (int b = 0; b < buckets; b++) {
            bucketStarts.add(snap.bucketStartMs(b));
        }

        return new Report(rangeKey, snap.from(), snap.to(), grouping, scope, limit, snap.bucketSeconds(),
                bucketStarts, total, snap.messageCount(), groupCount, snap.sourceCount(), eventsInTop,
                snap.truncated(), maxRows, snap.elapsedMs(), Instant.now(), cached, columns, groups);
    }

    private static Report.Source toSource(Snapshot snap, int sourceId, Long count) {
        final Snapshot.Source s = snap.source(sourceId);
        return new Report.Source(s.key(), s.nodeId(), snap.nodeLabel(s.nodeId()), s.ipAddr(), count == null ? 0 : count);
    }

    private static <K> List<K> topKeys(Map<K, Long> counts, int n) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.<K, Long>comparingByValue().reversed())
                .limit(n)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    private static Map<String, Long> sortByCount(Map<String, Long> counts) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    private static Map<String, Long> sortBySeverity(Map<String, Long> counts) {
        return counts.entrySet().stream()
                .sorted(Comparator.comparingInt(e -> SyslogUeis.severityRank(e.getKey())))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }
}
