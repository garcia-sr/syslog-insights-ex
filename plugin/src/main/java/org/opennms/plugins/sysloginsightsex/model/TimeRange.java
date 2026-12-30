package org.opennms.plugins.sysloginsightsex.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * The period a report covers. Relative ranges ("24h") are resolved against "now" when the report runs;
 * {@code all} has no lower bound and is only run after the user confirms it.
 */
public record TimeRange(String key, Instant from, Instant to) {

    public static final String ALL = "all";
    public static final String CUSTOM = "custom";

    /** Bucket widths for the time heatmap, smallest first. */
    private static final long[] BUCKET_LADDER_SECONDS = {
            60, 300, 900, 1800, 3600, 3 * 3600, 6 * 3600, 12 * 3600, 86400, 7 * 86400, 30 * 86400};
    private static final int MAX_BUCKETS = 48;

    public TimeRange {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(to, "to");
        if (from != null && !from.isBefore(to)) {
            throw new IllegalArgumentException("The start of the time range must be before its end.");
        }
    }

    public boolean isEverything() {
        return ALL.equals(key);
    }

    /** Relative ranges and "everything" are cached by key alone, custom ranges by their bounds. */
    public String cacheKey() {
        return CUSTOM.equals(key) ? key + ":" + from.toEpochMilli() + "-" + to.toEpochMilli() : key;
    }

    /**
     * @param range  1h, 24h, 7d, 30d, custom or all
     * @param fromMs start of a custom range, epoch milliseconds
     * @param toMs   end of a custom range, epoch milliseconds (defaults to now)
     */
    public static TimeRange parse(String range, Long fromMs, Long toMs, Instant now) {
        final String key = range == null || range.isBlank() ? "24h" : range.trim();
        switch (key) {
            case "1h":
                return new TimeRange(key, now.minus(Duration.ofHours(1)), now);
            case "24h":
                return new TimeRange(key, now.minus(Duration.ofHours(24)), now);
            case "7d":
                return new TimeRange(key, now.minus(Duration.ofDays(7)), now);
            case "30d":
                return new TimeRange(key, now.minus(Duration.ofDays(30)), now);
            case ALL:
                return new TimeRange(key, null, now);
            case CUSTOM:
                if (fromMs == null) {
                    throw new IllegalArgumentException("A custom time range needs a start ('from').");
                }
                return new TimeRange(key, Instant.ofEpochMilli(fromMs), toMs == null ? now : Instant.ofEpochMilli(toMs));
            default:
                throw new IllegalArgumentException("Unknown time range '" + key + "'. Use 1h, 24h, 7d, 30d, custom or all.");
        }
    }

    /** Smallest bucket width that keeps the heatmap at or under {@value #MAX_BUCKETS} columns. */
    public static long bucketSecondsFor(Instant from, Instant to) {
        final long span = Math.max(1, Duration.between(from, to).getSeconds());
        for (long width : BUCKET_LADDER_SECONDS) {
            if (span / width < MAX_BUCKETS) {
                return width;
            }
        }
        // Spans of many years: widen the largest step until it fits.
        return (span / MAX_BUCKETS) + 1;
    }
}
