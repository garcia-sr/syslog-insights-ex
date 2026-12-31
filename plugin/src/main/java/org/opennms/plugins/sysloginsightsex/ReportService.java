package org.opennms.plugins.sysloginsightsex;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;

import org.opennms.plugins.sysloginsightsex.db.SyslogEventRepository;
import org.opennms.plugins.sysloginsightsex.model.Report;
import org.opennms.plugins.sysloginsightsex.model.ReportBuilder;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;
import org.opennms.plugins.sysloginsightsex.model.TimeRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs reports with two protections for the database:
 * <ul>
 *   <li>Results are cached (default 5 minutes), so refreshing the page, switching between pattern and exact
 *       grouping, changing Top N or exporting never queries the database again.</li>
 *   <li>Only one database query runs at a time across all users; a second request gets "busy" instead
 *       of starting a parallel scan.</li>
 * </ul>
 * Settings come from {@code etc/org.opennms.plugins.sysloginsightsex.cfg}.
 */
public class ReportService {
    private static final Logger LOG = LoggerFactory.getLogger(ReportService.class);

    /** Thrown when another report is already querying the database. */
    public static class BusyException extends RuntimeException {
        public BusyException() {
            super("Another Syslog Insights Ex report is already running. Try again when it finishes.");
        }
    }

    /** Thrown when "everything" is requested without confirmation or is disabled. */
    public static class ConfirmationRequiredException extends RuntimeException {
        public ConfirmationRequiredException(String message) {
            super(message);
        }
    }

    private static final int MAX_CACHE_ENTRIES = 4;

    private final SyslogEventRepository repository;
    private final Clock clock;
    private final Semaphore queryPermit = new Semaphore(1);
    private final Map<String, Snapshot> cache = new LinkedHashMap<>();

    private int statementTimeoutSeconds = 180;
    private int maxRows = 500_000;
    private int cacheTtlSeconds = 300;
    private boolean allowEverything = true;

    public ReportService(SyslogEventRepository repository) {
        this(repository, Clock.systemUTC());
    }

    ReportService(SyslogEventRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
    }

    public Report report(TimeRange range, Report.Grouping grouping, Report.Scope scope, int limit,
                         boolean confirmed, boolean refresh) throws Exception {
        final String key = scope + "|" + range.cacheKey();
        final boolean fromCache = !refresh && cached(key) != null;
        final Snapshot snap = snapshot(range, scope, confirmed, refresh);
        Report report = ReportBuilder.build(snap, range.key(), grouping, scope, limit, maxRows, fromCache);
        if (loadMissingExamples(snap, report)) {
            report = ReportBuilder.build(snap, range.key(), grouping, scope, limit, maxRows, fromCache);
        }
        return report;
    }

    /**
     * The grouped rows for a scope and time range: from the cache when fresh, otherwise from one database
     * query (only one runs at a time). Reports and regex tests on the definition page share it.
     */
    /** True when the snapshot for this scope and time range is in the cache and still fresh. */
    public boolean isCached(TimeRange range, Report.Scope scope) {
        return cached(scope + "|" + range.cacheKey()) != null;
    }

    public Snapshot snapshot(TimeRange range, Report.Scope scope, boolean confirmed, boolean refresh) throws Exception {
        if (range.isEverything()) {
            if (!allowEverything) {
                throw new ConfirmationRequiredException("The Everything time range is disabled (allowEverything=false).");
            }
            if (!confirmed) {
                throw new ConfirmationRequiredException("Reporting on all stored events requires confirmation.");
            }
        }
        final String key = scope + "|" + range.cacheKey();
        Snapshot snap = refresh ? null : cached(key);
        if (snap != null) {
            return snap;
        }
        if (!queryPermit.tryAcquire()) {
            throw new BusyException();
        }
        try {
            // Another request may have filled the cache while we waited for the permit.
            snap = refresh ? null : cached(key);
            if (snap == null) {
                snap = repository.load(range, scope, statementTimeoutSeconds, maxRows);
                synchronized (cache) {
                    cache.remove(key);
                    cache.put(key, snap);
                    while (cache.size() > MAX_CACHE_ENTRIES) {
                        final Iterator<String> oldest = cache.keySet().iterator();
                        oldest.next();
                        oldest.remove();
                    }
                }
            }
            return snap;
        } finally {
            queryPermit.release();
        }
    }

    /**
     * Looks up process / facility / severity for the example events of the groups on screen that don't
     * have them yet. Tiny (one key lookup per shown group) and cached in the snapshot, so it doesn't take
     * the query permit. A failure only leaves those fields empty; the report itself still succeeds.
     *
     * @return true if anything was loaded and the report should be rebuilt
     */
    private boolean loadMissingExamples(Snapshot snap, Report report) {
        final List<Long> missing = new ArrayList<>();
        for (Report.Group g : report.groups()) {
            if (!snap.hasExample(g.exampleEventId())) {
                missing.add(g.exampleEventId());
            }
        }
        if (missing.isEmpty()) {
            return false;
        }
        try {
            repository.loadExamples(missing, Math.min(statementTimeoutSeconds, 30)).forEach(snap::putExample);
            return true;
        } catch (Exception e) {
            LOG.warn("Syslog Insights Ex: could not load example syslog fields: {}", e.getMessage());
            return false;
        }
    }

    private Snapshot cached(String key) {
        synchronized (cache) {
            final Snapshot snap = cache.get(key);
            if (snap == null) {
                return null;
            }
            if (Duration.between(snap.createdAt(), Instant.now(clock)).getSeconds() >= cacheTtlSeconds) {
                cache.remove(key);
                return null;
            }
            return snap;
        }
    }

    public SyslogEventRepository.TableStats tableStats() throws Exception {
        return repository.tableStats();
    }

    public Instant now() {
        return Instant.now(clock);
    }

    public boolean isBusy() {
        return queryPermit.availablePermits() == 0;
    }

    // Setters are called by Blueprint with values from the .cfg file.
    public void setStatementTimeoutSeconds(int value) { this.statementTimeoutSeconds = Math.max(5, value); }
    public void setMaxRows(int value) { this.maxRows = Math.max(1000, value); }
    public void setCacheTtlSeconds(int value) { this.cacheTtlSeconds = Math.max(0, value); }
    public void setAllowEverything(boolean value) { this.allowEverything = value; }

    public int getStatementTimeoutSeconds() { return statementTimeoutSeconds; }
    public int getMaxRows() { return maxRows; }
    public int getCacheTtlSeconds() { return cacheTtlSeconds; }
    public boolean isAllowEverything() { return allowEverything; }
}
