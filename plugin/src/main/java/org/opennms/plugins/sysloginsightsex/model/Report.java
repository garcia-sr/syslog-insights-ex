package org.opennms.plugins.sysloginsightsex.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** One rendered report: the top message groups for a time range, ready for JSON, CSV or Excel. */
public record Report(
        String rangeKey,
        Instant from,
        Instant to,
        Grouping grouping,
        Scope scope,
        int limit,
        long bucketSeconds,
        List<Long> bucketStarts,
        long totalEvents,
        int distinctMessages,
        int groupCount,
        int sourceCount,
        long eventsInTopGroups,
        boolean truncated,
        int maxRows,
        long queryMs,
        Instant generatedAt,
        boolean cached,
        List<Source> sourceColumns,
        List<Group> groups) {

    public enum Grouping { PATTERN, EXACT }

    public enum Scope { GENERIC, ALL_SYSLOG }

    /** A node, or for unprovisioned senders their IP address or syslog hostname ({@code ipAddr}). */
    public record Source(String key, Integer nodeId, String label, String ipAddr, long count) {
        public String displayName() {
            if (label != null && !label.isBlank()) {
                return label;
            }
            if (nodeId != null) {
                return "Node " + nodeId;
            }
            return ipAddr == null || ipAddr.isBlank() ? "(unknown sender)" : ipAddr;
        }
    }

    /**
     * One row of the report.
     *
     * @param key          the pattern (grouping PATTERN) or the exact message (grouping EXACT)
     * @param sample       the most frequent raw message in the group
     * @param example      syslog fields (process, facility, severity) of one event carrying {@code sample};
     *                     null until loaded, or if the lookup failed
     * @param variants     how many distinct raw messages the group contains
     * @param series       event count per time bucket, aligned to {@link Report#bucketStarts()}
     * @param sourceCounts event count per column of {@link Report#sourceColumns()}
     * @param topSources   up to five nodes that sent the most messages in this group
     */
    public record Group(
            int rank,
            String key,
            String sample,
            long exampleEventId,
            Snapshot.Example example,
            long count,
            double percent,
            int variants,
            int sources,
            long firstSeen,
            long lastSeen,
            Map<String, Long> severities,
            Map<String, Long> facilities,
            Map<String, Long> otherUeis,
            long[] series,
            long[] sourceCounts,
            List<Source> topSources) {
    }
}
