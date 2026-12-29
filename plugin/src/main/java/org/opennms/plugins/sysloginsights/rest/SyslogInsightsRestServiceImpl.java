package org.opennms.plugins.sysloginsights.rest;

import java.sql.SQLException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

import org.opennms.plugins.sysloginsights.ReportService;
import org.opennms.plugins.sysloginsights.db.SyslogEventRepository;
import org.opennms.plugins.sysloginsights.export.CsvExporter;
import org.opennms.plugins.sysloginsights.export.JsonWriter;
import org.opennms.plugins.sysloginsights.export.XlsxExporter;
import org.opennms.plugins.sysloginsights.model.Report;
import org.opennms.plugins.sysloginsights.model.TimeRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SyslogInsightsRestServiceImpl implements SyslogInsightsRestService {
    private static final Logger LOG = LoggerFactory.getLogger(SyslogInsightsRestServiceImpl.class);

    private static final int MAX_LIMIT = 1000;
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ReportService service;
    private final String version;

    public SyslogInsightsRestServiceImpl(ReportService service, String version) {
        this.service = Objects.requireNonNull(service);
        this.version = version;
    }

    @Override
    public Response info() {
        final JsonWriter w = new JsonWriter().beginObject()
                .field("version", version)
                .field("busy", service.isBusy())
                .field("allowEverything", service.isAllowEverything())
                .field("maxRows", service.getMaxRows())
                .field("statementTimeoutSeconds", service.getStatementTimeoutSeconds())
                .field("cacheTtlSeconds", service.getCacheTtlSeconds());
        try {
            final SyslogEventRepository.TableStats stats = service.tableStats();
            w.field("approxEvents", stats.approxEvents())
                    .field("oldestEvent", stats.oldestEvent() == null ? null : stats.oldestEvent().toEpochMilli());
        } catch (Exception e) {
            LOG.warn("Syslog Insights: could not read table statistics", e);
            w.field("approxEvents", null).field("oldestEvent", null);
        }
        return json(200, w.endObject().toString());
    }

    @Override
    public Response report(String range, Long from, Long to, String grouping, String scope, int limit,
                           boolean confirm, boolean refresh) {
        try {
            final Report report = run(range, from, to, grouping, scope, limit, confirm, refresh);
            return json(200, JsonWriter.report(report));
        } catch (Exception e) {
            return failure(e);
        }
    }

    @Override
    public Response export(String format, String timeZone, String range, Long from, Long to, String grouping,
                           String scope, int limit, boolean confirm) {
        try {
            final ZoneId zone = parseZone(timeZone);
            final Report report = run(range, from, to, grouping, scope, limit, confirm, false);
            final String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(zone).format(report.generatedAt());
            final String base = "syslog-insights-" + report.rangeKey() + "-" + stamp;
            final String fmt = format == null ? "xlsx" : format.toLowerCase(Locale.ROOT);
            return switch (fmt) {
                case "csv" -> download(CsvExporter.export(report, zone), "text/csv; charset=utf-8", base + ".csv");
                case "xlsx", "excel" -> download(XlsxExporter.export(report, zone), XLSX, base + ".xlsx");
                default -> throw new IllegalArgumentException("Unknown export format '" + format + "'. Use csv or xlsx.");
            };
        } catch (Exception e) {
            return failure(e);
        }
    }

    private Report run(String range, Long from, Long to, String grouping, String scope, int limit,
                       boolean confirm, boolean refresh) throws Exception {
        final TimeRange timeRange = TimeRange.parse(range, from, to, service.now());
        final Report.Grouping g = switch (grouping == null ? "pattern" : grouping.toLowerCase(Locale.ROOT)) {
            case "pattern" -> Report.Grouping.PATTERN;
            case "exact" -> Report.Grouping.EXACT;
            default -> throw new IllegalArgumentException("Unknown grouping '" + grouping + "'. Use pattern or exact.");
        };
        final Report.Scope s = switch (scope == null ? "generic" : scope.toLowerCase(Locale.ROOT)) {
            case "generic" -> Report.Scope.GENERIC;
            case "all" -> Report.Scope.ALL_SYSLOG;
            default -> throw new IllegalArgumentException("Unknown scope '" + scope + "'. Use generic or all.");
        };
        return service.report(timeRange, g, s, Math.max(1, Math.min(MAX_LIMIT, limit)), confirm, refresh);
    }

    private static ZoneId parseZone(String tz) {
        if (tz == null || tz.isBlank()) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneId.of(tz);
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown time zone '" + tz + "'.");
        }
    }

    private static Response failure(Exception e) {
        if (e instanceof IllegalArgumentException) {
            return json(400, JsonWriter.error("bad-request", e.getMessage()));
        }
        if (e instanceof ReportService.ConfirmationRequiredException) {
            return json(409, JsonWriter.error("confirm-required", e.getMessage()));
        }
        if (e instanceof ReportService.BusyException) {
            return json(429, JsonWriter.error("busy", e.getMessage()));
        }
        if (e instanceof SQLException sql && "57014".equals(sql.getSQLState())) {
            // query_canceled: our statement_timeout fired
            return json(503, JsonWriter.error("timeout",
                    "The database query took longer than the configured limit and was stopped. Choose a shorter time range."));
        }
        LOG.error("Syslog Insights: report failed", e);
        return json(500, JsonWriter.error("error",
                "The report failed: " + e.getMessage() + ". See karaf.log for details."));
    }

    private static Response json(int status, String body) {
        return Response.status(status).type(MediaType.APPLICATION_JSON_TYPE.withCharset("UTF-8"))
                .header("Cache-Control", "no-store").entity(body).build();
    }

    private static Response download(byte[] body, String type, String filename) {
        return Response.ok(body, type)
                .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
                .header("Cache-Control", "no-store")
                .build();
    }
}
