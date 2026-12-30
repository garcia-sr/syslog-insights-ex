package org.opennms.plugins.sysloginsightsex.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The result of one database query, kept in a compact form so it can be cached and regrouped
 * (pattern or exact) without querying again.
 *
 * <p>Each row is one (message, UEI, node, time bucket) combination with its event count. Strings are
 * stored once and rows refer to them by index, so a large result costs tens of megabytes, not hundreds.</p>
 */
public final class Snapshot {

    /**
     * Syslog fields of one example event, for writing a syslogd-configuration rule. Any field may be null
     * (older events or non-syslog UEIs may lack the parameter).
     */
    public record Example(String process, String facility, String severity) {
    }

    /** Where an event came from: a provisioned node, or (when no node matched) the sender IP or syslog hostname. */
    public record Source(Integer nodeId, String ipAddr) {
        public String key() {
            return nodeId != null ? "node:" + nodeId : "ip:" + (ipAddr == null ? "" : ipAddr);
        }
    }

    private final Instant from;
    private final Instant to;
    private final long bucketSeconds;
    private final long firstBucket;
    private final int bucketCount;

    private final List<String> messages = new ArrayList<>();
    private final Map<String, Integer> messageIds = new HashMap<>();
    private final List<String> ueis = new ArrayList<>();
    private final Map<String, Integer> ueiIds = new HashMap<>();
    private final List<Source> sources = new ArrayList<>();
    private final Map<Source, Integer> sourceIds = new HashMap<>();
    private final Map<Integer, String> nodeLabels = new HashMap<>();

    private int size;
    private int[] rowMessage = new int[1024];
    private int[] rowUei = new int[1024];
    private int[] rowSource = new int[1024];
    private int[] rowBucket = new int[1024];
    private long[] rowCount = new long[1024];
    private long[] rowFirst = new long[1024];
    private long[] rowLast = new long[1024];
    private long[] rowExample = new long[1024];

    private boolean truncated;
    private long elapsedMs;
    private final Instant createdAt = Instant.now();

    private volatile int[] patternOfMessage;
    private volatile List<String> patterns;

    public Snapshot(Instant from, Instant to, long bucketSeconds) {
        this.from = Objects.requireNonNull(from);
        this.to = Objects.requireNonNull(to);
        this.bucketSeconds = bucketSeconds;
        this.firstBucket = Math.floorDiv(from.getEpochSecond(), bucketSeconds);
        this.bucketCount = (int) (Math.floorDiv(to.getEpochSecond(), bucketSeconds) - firstBucket + 1);
    }

    /**
     * @param absoluteBucket floor(epochSeconds / bucketSeconds) of the events in this row
     */
    public void addRow(String message, String uei, Integer nodeId, String ipAddr, long absoluteBucket,
                       long count, long firstMs, long lastMs, long exampleEventId) {
        if (size == rowMessage.length) {
            grow();
        }
        rowMessage[size] = intern(message == null ? "" : message, messages, messageIds);
        rowUei[size] = intern(uei, ueis, ueiIds);
        final Source source = new Source(nodeId, nodeId == null ? ipAddr : null);
        rowSource[size] = sourceIds.computeIfAbsent(source, s -> {
            sources.add(s);
            return sources.size() - 1;
        });
        rowBucket[size] = (int) Math.max(0, Math.min(bucketCount - 1, absoluteBucket - firstBucket));
        rowCount[size] = count;
        rowFirst[size] = firstMs;
        rowLast[size] = lastMs;
        rowExample[size] = exampleEventId;
        size++;
    }

    private static int intern(String value, List<String> values, Map<String, Integer> ids) {
        return ids.computeIfAbsent(value, v -> {
            values.add(v);
            return values.size() - 1;
        });
    }

    private void grow() {
        final int n = rowMessage.length * 2;
        rowMessage = Arrays.copyOf(rowMessage, n);
        rowUei = Arrays.copyOf(rowUei, n);
        rowSource = Arrays.copyOf(rowSource, n);
        rowBucket = Arrays.copyOf(rowBucket, n);
        rowCount = Arrays.copyOf(rowCount, n);
        rowFirst = Arrays.copyOf(rowFirst, n);
        rowLast = Arrays.copyOf(rowLast, n);
        rowExample = Arrays.copyOf(rowExample, n);
    }

    /** Pattern index for every message index; computed once per snapshot, then reused. */
    public int[] patternOfMessage() {
        int[] result = patternOfMessage;
        if (result == null) {
            synchronized (this) {
                result = patternOfMessage;
                if (result == null) {
                    final List<String> found = new ArrayList<>();
                    final Map<String, Integer> ids = new HashMap<>();
                    result = new int[messages.size()];
                    for (int i = 0; i < result.length; i++) {
                        result[i] = intern(MessageMasker.mask(messages.get(i)), found, ids);
                    }
                    patterns = found;
                    patternOfMessage = result;
                }
            }
        }
        return result;
    }

    public List<String> patterns() {
        patternOfMessage();
        return patterns;
    }

    /** Example details loaded so far, by event id; filled lazily for the groups that are shown. */
    private final Map<Long, Example> examples = new java.util.concurrent.ConcurrentHashMap<>();

    public Example example(long eventId) {
        return examples.get(eventId);
    }

    public boolean hasExample(long eventId) {
        return examples.containsKey(eventId);
    }

    public void putExample(long eventId, Example example) {
        examples.put(eventId, example);
    }

    public void putNodeLabel(int nodeId, String label) {
        nodeLabels.put(nodeId, label);
    }

    public String nodeLabel(Integer nodeId) {
        return nodeId == null ? null : nodeLabels.get(nodeId);
    }

    public List<Integer> nodeIds() {
        final List<Integer> ids = new ArrayList<>();
        for (Source s : sources) {
            if (s.nodeId() != null) {
                ids.add(s.nodeId());
            }
        }
        return ids;
    }

    public int size() { return size; }
    public int rowMessage(int row) { return rowMessage[row]; }
    public int rowUei(int row) { return rowUei[row]; }
    public int rowSource(int row) { return rowSource[row]; }
    public int rowBucket(int row) { return rowBucket[row]; }
    public long rowCount(int row) { return rowCount[row]; }
    public long rowFirst(int row) { return rowFirst[row]; }
    public long rowLast(int row) { return rowLast[row]; }
    /** One event id from this row (the lowest), used to look up the example's syslog fields. */
    public long rowExample(int row) { return rowExample[row]; }

    public String message(int id) { return messages.get(id); }
    public int messageCount() { return messages.size(); }
    public String uei(int id) { return ueis.get(id); }
    public Source source(int id) { return sources.get(id); }
    public int sourceCount() { return sources.size(); }

    public Instant from() { return from; }
    public Instant to() { return to; }
    public long bucketSeconds() { return bucketSeconds; }
    public int bucketCount() { return bucketCount; }
    public long bucketStartMs(int index) { return (firstBucket + index) * bucketSeconds * 1000L; }

    public boolean truncated() { return truncated; }
    public void setTruncated(boolean truncated) { this.truncated = truncated; }
    public long elapsedMs() { return elapsedMs; }
    public void setElapsedMs(long elapsedMs) { this.elapsedMs = elapsedMs; }
    public Instant createdAt() { return createdAt; }
}
