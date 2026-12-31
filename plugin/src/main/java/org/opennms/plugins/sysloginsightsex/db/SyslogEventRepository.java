package org.opennms.plugins.sysloginsightsex.db;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import javax.sql.DataSource;

import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender;
import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender.StoredSyslog;
import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender.TestEvent;
import org.opennms.plugins.sysloginsightsex.model.Report;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;
import org.opennms.plugins.sysloginsightsex.model.SyslogUeis;
import org.opennms.plugins.sysloginsightsex.model.TimeRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads syslog events through OpenNMS' own connection pool (the {@link DataSource} OpenNMS publishes in
 * OSGi), so the plugin opens no extra connections and needs no database credentials.
 *
 * <p>Keeping the load low:</p>
 * <ul>
 *   <li>The database does the counting: it groups events by (message, UEI, node, time bucket) and returns
 *       one row per combination, not one row per event.</li>
 *   <li>Every query except "everything" is bounded on {@code events.eventtime}, which is indexed.</li>
 *   <li>Generic syslogd events are matched on an explicit UEI list ({@code eventuei = ANY(?)}) so the UEI
 *       index stays usable; a {@code LIKE 'uei.opennms.org/syslogd/%'} would not use it.</li>
 *   <li>The message comes from {@code event_parameters}, whose primary key is (eventid, name), so each
 *       lookup is a direct key lookup.</li>
 *   <li>Read-only transaction, a per-query {@code statement_timeout}, streamed rows (cursor fetch), and a
 *       row cap after which reading stops and the report is marked partial.</li>
 * </ul>
 */
public class SyslogEventRepository implements SyslogTestSender.Events {
    private static final Logger LOG = LoggerFactory.getLogger(SyslogEventRepository.class);

    private static final int FETCH_SIZE = 2000;

    // When Syslogd cannot match the sender to a node it stores neither nodeid nor ipaddr; the hostname
    // from the syslog header (event parameter "hostname") is then the only way to tell senders apart.
    // The sub-select runs only for those events, so provisioned senders cost nothing extra.
    private static final String QUERY = """
            SELECT p.value AS message,
                   e.eventuei,
                   e.nodeid,
                   COALESCE(e.ipaddr, CASE WHEN e.nodeid IS NULL THEN
                       (SELECT h.value FROM event_parameters h WHERE h.eventid = e.eventid AND h.name = 'hostname')
                   END) AS sender,
                   floor(extract(epoch FROM e.eventtime) / ?)::bigint AS bucket,
                   count(*) AS events,
                   min(e.eventtime) AS first_seen,
                   max(e.eventtime) AS last_seen,
                   min(e.eventid) AS example_event
              FROM events e
              JOIN event_parameters p ON p.eventid = e.eventid AND p.name = 'syslogmessage'
             WHERE %s
             GROUP BY 1, 2, 3, 4, 5
            """;

    private final DataSource dataSource;

    public SyslogEventRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    /**
     * Runs the grouped query and returns its rows as a {@link Snapshot}.
     *
     * @param maxRows stop reading after this many grouped rows and mark the snapshot as truncated
     */
    public Snapshot load(TimeRange range, Report.Scope scope, int statementTimeoutSeconds, int maxRows) throws SQLException {
        final long started = System.nanoTime();
        try (Connection conn = dataSource.getConnection()) {
            final boolean wasAutoCommit = conn.getAutoCommit();
            final boolean wasReadOnly = conn.isReadOnly();
            try {
                // A transaction is required for PostgreSQL to stream rows with a cursor instead of
                // buffering the whole result in memory.
                conn.setAutoCommit(false);
                conn.setReadOnly(true);
                try (Statement st = conn.createStatement()) {
                    st.execute("SET LOCAL statement_timeout = " + Math.max(1, statementTimeoutSeconds) * 1000L);
                }

                Instant from = range.from();
                if (from == null) {
                    from = oldestEvent(conn);
                    if (from == null || !from.isBefore(range.to())) {
                        from = range.to().minusSeconds(3600);
                    }
                }
                final long bucketSeconds = TimeRange.bucketSecondsFor(from, range.to());
                final Snapshot snap = new Snapshot(from, range.to(), bucketSeconds);

                final StringBuilder where = new StringBuilder();
                where.append(range.from() == null ? "e.eventtime <= ?" : "e.eventtime >= ? AND e.eventtime < ?");
                where.append(scope == Report.Scope.GENERIC ? " AND e.eventuei = ANY (?)" : " AND e.eventsource = 'syslogd'");

                try (PreparedStatement ps = conn.prepareStatement(String.format(QUERY, where),
                        ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                    ps.setFetchSize(FETCH_SIZE);
                    int i = 1;
                    ps.setLong(i++, bucketSeconds);
                    if (range.from() != null) {
                        ps.setTimestamp(i++, Timestamp.from(range.from()));
                    }
                    ps.setTimestamp(i++, Timestamp.from(range.to()));
                    Array ueis = null;
                    if (scope == Report.Scope.GENERIC) {
                        ueis = conn.createArrayOf("varchar", SyslogUeis.generic().toArray());
                        ps.setArray(i, ueis);
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            if (snap.size() >= maxRows) {
                                snap.setTruncated(true);
                                break;
                            }
                            final int nodeId = rs.getInt(3);
                            final Integer node = rs.wasNull() ? null : nodeId;
                            snap.addRow(rs.getString(1), rs.getString(2), node, rs.getString(4), rs.getLong(5),
                                    rs.getLong(6), rs.getTimestamp(7).getTime(), rs.getTimestamp(8).getTime(), rs.getLong(9));
                        }
                    } finally {
                        if (ueis != null) {
                            ueis.free();
                        }
                    }
                }
                loadNodeLabels(conn, snap);
                snap.setElapsedMs((System.nanoTime() - started) / 1_000_000);
                LOG.info("Syslog Insights Ex: range={} scope={} rows={} messages={} truncated={} in {} ms",
                        range.key(), scope, snap.size(), snap.messageCount(), snap.truncated(), snap.elapsedMs());
                return snap;
            } finally {
                // Nothing was written; end the read-only transaction and hand the connection back clean.
                try {
                    conn.rollback();
                    conn.setReadOnly(wasReadOnly);
                    conn.setAutoCommit(wasAutoCommit);
                } catch (SQLException e) {
                    LOG.warn("Syslog Insights Ex: could not reset pooled connection: {}", e.getMessage());
                }
            }
        }
    }

    /**
     * Syslog fields of a few example events (process name, facility, severity), for the rows on screen.
     * At most one primary-key lookup per event and parameter, so it costs next to nothing.
     *
     * @return one entry per requested id; fields are null when the event lacks that parameter
     */
    public Map<Long, Snapshot.Example> loadExamples(Collection<Long> eventIds, int statementTimeoutSeconds) throws SQLException {
        final Map<Long, Snapshot.Example> result = new HashMap<>();
        if (eventIds.isEmpty()) {
            return result;
        }
        final Map<Long, Map<String, String>> params = new HashMap<>();
        try (Connection conn = dataSource.getConnection()) {
            final boolean wasAutoCommit = conn.getAutoCommit();
            final boolean wasReadOnly = conn.isReadOnly();
            try {
                conn.setAutoCommit(false);
                conn.setReadOnly(true);
                try (Statement st = conn.createStatement()) {
                    st.execute("SET LOCAL statement_timeout = " + Math.max(1, statementTimeoutSeconds) * 1000L);
                }
                final Array ids = conn.createArrayOf("int8", eventIds.toArray());
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT eventid, name, value FROM event_parameters"
                                + " WHERE eventid = ANY (?) AND name IN ('process', 'service', 'severity')")) {
                    ps.setArray(1, ids);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            params.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getString(2), rs.getString(3));
                        }
                    }
                } finally {
                    ids.free();
                }
            } finally {
                try {
                    conn.rollback();
                    conn.setReadOnly(wasReadOnly);
                    conn.setAutoCommit(wasAutoCommit);
                } catch (SQLException e) {
                    LOG.warn("Syslog Insights Ex: could not reset pooled connection: {}", e.getMessage());
                }
            }
        }
        for (Long id : eventIds) {
            final Map<String, String> p = params.getOrDefault(id, Map.of());
            result.put(id, new Snapshot.Example(blankToNull(p.get("process")), blankToNull(p.get("service")), blankToNull(p.get("severity"))));
        }
        return result;
    }

    public record ReloadAnswer(String uei, String reason) {
    }

    /** The newest reloadDaemonConfigSuccessful / Failed event a daemon sent since the given time. */
    public Optional<ReloadAnswer> reloadAnswer(String daemon, Instant since) throws SQLException {
        final String sql = "SELECT e.eventuei,"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'reason') AS reason"
                + " FROM events e"
                + " WHERE e.eventuei IN ('uei.opennms.org/internal/reloadDaemonConfigSuccessful', 'uei.opennms.org/internal/reloadDaemonConfigFailed')"
                + " AND e.eventtime >= ? AND lower(e.eventsource) = lower(?)"
                + " ORDER BY e.eventtime DESC LIMIT 1";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.from(since));
            ps.setString(2, daemon);
            ps.setQueryTimeout(10);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(new ReloadAnswer(rs.getString(1), rs.getString(2))) : Optional.empty();
            }
        }
    }

    /** One Syslogd event by id (primary-key lookups only); empty when it does not exist or did not come from Syslogd. */
    @Override
    public Optional<StoredSyslog> storedSyslog(long eventId) throws SQLException {
        final String sql = "SELECT e.eventuei,"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'syslogmessage'),"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'process'),"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'service'),"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'severity')"
                + " FROM events e WHERE e.eventid = ? AND e.eventsource = 'syslogd'";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, eventId);
            ps.setQueryTimeout(10);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                        ? Optional.of(new StoredSyslog(eventId, rs.getString(1), rs.getString(2), blankToNull(rs.getString(3)),
                                blankToNull(rs.getString(4)), blankToNull(rs.getString(5))))
                        : Optional.empty();
            }
        }
    }

    /** The newest event id (primary-key lookup), so a later search only looks at events created after it. */
    @Override
    public long maxEventId() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement()) {
            st.setQueryTimeout(10);
            try (ResultSet rs = st.executeQuery("SELECT max(eventid) FROM events")) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    /**
     * The Syslogd event with the given {@code hostname} parameter among events newer than {@code afterEventId}:
     * a primary-key range scan over the few events created since, never the whole table.
     */
    @Override
    public Optional<TestEvent> testEvent(String hostTag, long afterEventId) throws SQLException {
        final String sql = "SELECT e.eventid, e.eventuei, e.eventlogmsg, e.eventseverity, e.nodeid, n.nodelabel, e.alarmid,"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'syslogmessage'),"
                + " (SELECT p.value FROM event_parameters p WHERE p.eventid = e.eventid AND p.name = 'process')"
                + " FROM events e"
                + " JOIN event_parameters h ON h.eventid = e.eventid AND h.name = 'hostname' AND h.value = ?"
                + " LEFT JOIN node n ON n.nodeid = e.nodeid"
                + " WHERE e.eventid > ? AND e.eventsource = 'syslogd'"
                + " ORDER BY e.eventid DESC LIMIT 1";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, hostTag);
            ps.setLong(2, afterEventId);
            ps.setQueryTimeout(10);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                final int node = rs.getInt(5);
                final Integer nodeId = rs.wasNull() ? null : node;
                final int alarm = rs.getInt(7);
                final Integer alarmId = rs.wasNull() ? null : alarm;
                return Optional.of(new TestEvent(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), nodeId,
                        rs.getString(6), alarmId, rs.getString(8), blankToNull(rs.getString(9))));
            }
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** Cheap facts for the "everything" warning: planner row estimate and oldest event (index lookups). */
    public TableStats tableStats() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement()) {
            // n_live_tup is maintained continuously by the statistics collector; pg_class.reltuples only
            // changes after (auto)ANALYZE and can be far behind after a burst of events. Neither counts rows.
            long approxEvents = -1;
            try (ResultSet rs = st.executeQuery("""
                    SELECT COALESCE(
                             (SELECT n_live_tup FROM pg_stat_user_tables WHERE relname = 'events' AND schemaname = current_schema()),
                             (SELECT reltuples::bigint FROM pg_class WHERE relname = 'events' AND relkind = 'r'))""")) {
                if (rs.next()) {
                    approxEvents = rs.getLong(1);
                }
            }
            return new TableStats(approxEvents, oldestEvent(conn));
        }
    }

    public record TableStats(long approxEvents, Instant oldestEvent) {
    }

    private static Instant oldestEvent(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT min(eventtime) FROM events")) {
            if (rs.next()) {
                final Timestamp ts = rs.getTimestamp(1);
                return ts == null ? null : ts.toInstant();
            }
            return null;
        }
    }

    private static void loadNodeLabels(Connection conn, Snapshot snap) throws SQLException {
        final List<Integer> ids = snap.nodeIds();
        if (ids.isEmpty()) {
            return;
        }
        final Array array = conn.createArrayOf("int4", ids.toArray());
        try (PreparedStatement ps = conn.prepareStatement("SELECT nodeid, nodelabel FROM node WHERE nodeid = ANY (?)")) {
            ps.setArray(1, array);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    snap.putNodeLabel(rs.getInt(1), rs.getString(2));
                }
            }
        } finally {
            array.free();
        }
    }
}
