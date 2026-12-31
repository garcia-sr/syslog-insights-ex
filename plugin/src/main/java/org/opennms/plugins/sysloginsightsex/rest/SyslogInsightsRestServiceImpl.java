package org.opennms.plugins.sysloginsightsex.rest;

import java.sql.SQLException;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import javax.ws.rs.core.SecurityContext;

import org.opennms.plugins.sysloginsightsex.ReportService;
import org.opennms.plugins.sysloginsightsex.db.SyslogEventRepository;
import org.opennms.plugins.sysloginsightsex.definition.EventXmlChecker;
import org.opennms.plugins.sysloginsightsex.definition.MessageTokenizer;
import org.opennms.plugins.sysloginsightsex.definition.RegexTester;
import org.opennms.plugins.sysloginsightsex.definition.SyslogRuleInstaller;
import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender;
import org.opennms.plugins.sysloginsightsex.definition.SyslogdReloader;
import org.opennms.plugins.sysloginsightsex.model.MessageSearch;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;
import org.opennms.plugins.sysloginsightsex.export.CsvExporter;
import org.opennms.plugins.sysloginsightsex.export.JsonWriter;
import org.opennms.plugins.sysloginsightsex.export.XlsxExporter;
import org.opennms.plugins.sysloginsightsex.model.Report;
import org.opennms.plugins.sysloginsightsex.model.TimeRange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SyslogInsightsRestServiceImpl implements SyslogInsightsRestService {
    private static final Logger LOG = LoggerFactory.getLogger(SyslogInsightsRestServiceImpl.class);

    private static final int MAX_LIMIT = 1000;
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** The OpenNMS role allowed to change the Syslogd configuration, as for every other configuration change. */
    private static final String ADMIN_ROLE = "ROLE_ADMIN";

    private final ReportService service;
    private final String version;
    private final SyslogRuleInstaller installer;
    private final SyslogdReloader reloader;
    private final EventXmlChecker eventChecker;
    private final SyslogTestSender testSender;

    public SyslogInsightsRestServiceImpl(ReportService service, String version) {
        this(service, version, null, null, null, null);
    }

    public SyslogInsightsRestServiceImpl(ReportService service, String version, SyslogRuleInstaller installer, SyslogdReloader reloader,
                                         EventXmlChecker eventChecker, SyslogTestSender testSender) {
        this.service = Objects.requireNonNull(service);
        this.version = version;
        this.installer = installer;
        this.reloader = reloader;
        this.eventChecker = eventChecker;
        this.testSender = testSender;
    }

    @Override
    public Response previewSyslogTest(String uei, long eventId) {
        if (testSender == null) {
            return json(501, JsonWriter.error("unavailable", "Sending test messages is not available."));
        }
        try {
            final JsonWriter w = new JsonWriter().beginObject();
            preview(w.name("preview"), testSender.preview(trim(uei), eventId));
            return json(200, w.endObject().toString());
        } catch (SyslogTestSender.Refused e) {
            return json(e.status(), JsonWriter.error(e.code(), e.getMessage()));
        } catch (Exception e) {
            return failure(e);
        }
    }

    @Override
    public Response sendSyslogTest(SecurityContext security, String uei, long eventId) {
        if (testSender == null) {
            return json(501, JsonWriter.error("unavailable", "Sending test messages is not available."));
        }
        if (!isAdmin(security)) {
            return json(403, JsonWriter.error("forbidden", "Sending a test message requires the ROLE_ADMIN role."));
        }
        try {
            final String user = security.getUserPrincipal() == null ? "?" : security.getUserPrincipal().getName();
            final JsonWriter w = new JsonWriter().beginObject();
            final SyslogTestSender.Result r = testSender.send(trim(uei), eventId, user);
            preview(w.name("preview"), r.sent());
            w.field("status", r.status()).field("exact", r.exact());
            if (r.event() != null) {
                final SyslogTestSender.TestEvent e = r.event();
                w.name("event").beginObject()
                        .field("id", e.eventId()).field("uei", e.uei()).field("logMessage", e.logMessage())
                        .field("severity", e.severity()).field("nodeId", e.nodeId()).field("nodeLabel", e.nodeLabel())
                        .field("alarmId", e.alarmId()).field("message", e.message()).field("process", e.process())
                        .endObject();
            }
            return json(200, w.endObject().toString());
        } catch (SyslogTestSender.Refused e) {
            return json(e.status(), JsonWriter.error(e.code(), e.getMessage()));
        } catch (Exception e) {
            return failure(e);
        }
    }

    private static void preview(JsonWriter w, SyslogTestSender.Preview p) {
        final SyslogRuleInstaller.ExistingRule r = p.rule();
        w.beginObject().field("line", p.line()).field("tag", p.tag()).field("eventId", p.eventId())
                .field("message", p.message()).field("process", p.process())
                .field("facility", p.facility()).field("severity", p.severity())
                .name("rule").beginObject().field("file", r.file()).field("order", r.order())
                .field("matchType", r.matchType()).field("expression", r.expression()).field("process", r.process())
                .endObject().endObject();
    }

    @Override
    public Response checkEventXml(String xml, String uei) {
        if (eventChecker == null) {
            return json(501, JsonWriter.error("unavailable", "Event XML validation is not available."));
        }
        final List<String> problems = eventChecker.check(xml, trim(uei));
        final JsonWriter w = new JsonWriter().beginObject().field("ok", problems.isEmpty()).name("problems").beginArray();
        for (String p : problems) w.value(p);
        return json(200, w.endArray().endObject().toString());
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
            LOG.warn("Syslog Insights Ex: could not read table statistics", e);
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
    public Response search(String q, String range, Long from, Long to, String scope, int limit, boolean confirm) {
        try {
            if (q == null || q.isBlank()) {
                return json(400, JsonWriter.error("bad-request", "Search text is required."));
            }
            final TimeRange timeRange = TimeRange.parse(range, from, to, service.now());
            final Report.Scope sc = parseScope(scope);
            final boolean cached = service.isCached(timeRange, sc);
            final Snapshot snap = service.snapshot(timeRange, sc, confirm, false);
            final MessageSearch.Result result = MessageSearch.search(snap, q, Math.max(1, Math.min(limit, 500)));
            return json(200, JsonWriter.search(result, snap, timeRange.key(), sc, cached));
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
            final String base = "syslog-insights-ex-" + report.rangeKey() + "-" + stamp;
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

    // --- definition builder ------------------------------------------------------------------

    @Override
    public Response definitionInfo(SecurityContext security) {
        final JsonWriter w = new JsonWriter().beginObject()
                .field("admin", isAdmin(security))
                .field("user", security == null || security.getUserPrincipal() == null ? null : security.getUserPrincipal().getName())
                .field("canInstall", installer != null && reloader != null);
        w.name("syslogFiles").beginArray();
        try {
            if (installer != null) {
                for (SyslogRuleInstaller.RuleFile f : installer.list()) {
                    w.beginObject().field("name", f.name()).field("managed", f.managed()).field("ueis", f.ueis()).endObject();
                }
            }
        } catch (Exception e) {
            LOG.warn("Syslog Insights Ex: could not list syslog rule files", e);
        }
        w.endArray();
        return json(200, w.endObject().toString());
    }

    @Override
    public Response tokens(String message) {
        if (message == null || message.isEmpty()) {
            return json(400, JsonWriter.error("bad-request", "No message given."));
        }
        final JsonWriter w = new JsonWriter().beginObject().field("message", message).name("segments").beginArray();
        for (MessageTokenizer.Segment s : MessageTokenizer.tokenize(message)) {
            w.beginObject().field("type", s.type()).field("kind", s.kind()).field("text", s.text())
                    .field("regex", s.regex()).field("name", s.name()).field("capture", s.capture()).endObject();
        }
        return json(200, w.endArray().endObject().toString());
    }

    @Override
    public Response testRegex(String regex, String sample, String range, Long from, Long to, String scope, boolean confirm) {
        try {
            RegexTester.compile(regex);
            final TimeRange timeRange = TimeRange.parse(range, from, to, service.now());
            final Snapshot snap = service.snapshot(timeRange, parseScope(scope), confirm, false);
            final RegexTester.Result r = RegexTester.test(snap, regex, sample);
            final JsonWriter w = new JsonWriter().beginObject()
                    .field("groupCount", r.groupCount())
                    .field("messagesChecked", r.messagesChecked()).field("messagesTotal", r.messagesTotal())
                    .field("eventsTotal", r.eventsTotal())
                    .field("matchedMessages", r.matchedMessages()).field("matchedEvents", r.matchedEvents())
                    .field("patternMessages", r.patternMessages()).field("patternEvents", r.patternEvents())
                    .field("patternMatchedMessages", r.patternMatchedMessages()).field("patternMatchedEvents", r.patternMatchedEvents())
                    .field("outsideMatchedMessages", r.outsideMatchedMessages()).field("outsideMatchedEvents", r.outsideMatchedEvents())
                    .field("avgMicros", r.avgMicros()).field("maxMicros", r.maxMicros())
                    .field("stopped", r.stopped()).field("stopReason", r.stopReason())
                    .field("from", snap.from() == null ? null : snap.from().toEpochMilli())
                    .field("to", snap.to() == null ? null : snap.to().toEpochMilli());
            samples(w, "matches", r.matches());
            samples(w, "patternMisses", r.patternMisses());
            samples(w, "outsideMatches", r.outsideMatches());
            return json(200, w.endObject().toString());
        } catch (Exception e) {
            return failure(e);
        }
    }

    private static void samples(JsonWriter w, String name, List<RegexTester.Sample> list) {
        w.name(name).beginArray();
        for (RegexTester.Sample s : list) {
            w.beginObject().field("message", s.message()).field("events", s.events()).field("groups", s.groups()).endObject();
        }
        w.endArray();
    }

    @Override
    public Response installSyslogRule(SecurityContext security, String file, String uei, String regex, String process, List<String> params, boolean confirm) {
        if (installer == null || reloader == null) {
            return json(501, JsonWriter.error("unavailable", "Rule installation is not available."));
        }
        if (!isAdmin(security)) {
            return json(403, JsonWriter.error("forbidden", "Modifying the Syslogd configuration requires the ROLE_ADMIN role."));
        }
        try {
            final SyslogRuleInstaller.Outcome o = installer.install(new SyslogRuleInstaller.Rule(
                    trim(file), trim(uei), regex, process == null || process.isBlank() ? null : process, params == null ? List.of() : params), confirm);
            final SyslogdReloader.Result reload = reloader.reload(Duration.ofSeconds(20));
            SyslogTestSender.AUDIT.info("{} installed Syslogd rule {} in {}; reload {}",
                    security.getUserPrincipal() == null ? "?" : security.getUserPrincipal().getName(), uei, o.file(), reload.status());
            return json(200, new JsonWriter().beginObject()
                    .field("file", o.file()).field("fileCreated", o.fileCreated())
                    .field("importAdded", o.importAdded()).field("backupDir", o.backupDir())
                    .field("reload", reload.status()).field("reloadMessage", reload.message())
                    .endObject().toString());
        } catch (SyslogRuleInstaller.ExistingRulesException e) {
            final boolean identical = e.rules().stream().anyMatch(SyslogRuleInstaller.ExistingRule::identical);
            final JsonWriter w = new JsonWriter().beginObject()
                    .field("error", identical ? "identical-rule" : "existing-rules")
                    .field("message", e.getMessage()).name("rules").beginArray();
            for (SyslogRuleInstaller.ExistingRule r : e.rules()) {
                w.beginObject().field("file", r.file()).field("order", r.order()).field("matchType", r.matchType())
                        .field("expression", r.expression()).field("process", r.process()).field("params", r.params())
                        .field("managed", r.managed()).field("identical", r.identical()).field("before", r.before())
                        .endObject();
            }
            return json(409, w.endArray().endObject().toString());
        } catch (SyslogRuleInstaller.NotManagedException e) {
            return json(409, JsonWriter.error("not-managed", e.getMessage()));
        } catch (IllegalStateException e) {
            return json(409, JsonWriter.error("conflict", e.getMessage()));
        } catch (Exception e) {
            return failure(e);
        }
    }

    private static boolean isAdmin(SecurityContext security) {
        return security != null && security.isUserInRole(ADMIN_ROLE);
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static Report.Scope parseScope(String scope) {
        return switch (scope == null ? "generic" : scope.toLowerCase(Locale.ROOT)) {
            case "generic" -> Report.Scope.GENERIC;
            case "all" -> Report.Scope.ALL_SYSLOG;
            default -> throw new IllegalArgumentException("Unknown scope '" + scope + "'. Use generic or all.");
        };
    }

    private Report run(String range, Long from, Long to, String grouping, String scope, int limit,
                       boolean confirm, boolean refresh) throws Exception {
        final TimeRange timeRange = TimeRange.parse(range, from, to, service.now());
        final Report.Grouping g = switch (grouping == null ? "pattern" : grouping.toLowerCase(Locale.ROOT)) {
            case "pattern" -> Report.Grouping.PATTERN;
            case "exact" -> Report.Grouping.EXACT;
            default -> throw new IllegalArgumentException("Unknown grouping '" + grouping + "'. Use pattern or exact.");
        };
        final Report.Scope s = parseScope(scope);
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
                    "The database query exceeded the configured time limit and was canceled. Select a shorter time range."));
        }
        LOG.error("Syslog Insights Ex: report failed", e);
        return json(500, JsonWriter.error("error",
                "Failed to generate the report: " + e.getMessage() + ". See karaf.log for details."));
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
