package org.opennms.plugins.sysloginsightsex.export;

import java.util.List;
import java.util.Map;

import org.opennms.plugins.sysloginsightsex.model.MessageSearch;
import org.opennms.plugins.sysloginsightsex.model.Report;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;

/**
 * Hand-written JSON so the bundle needs no JSON library: which Jackson version OpenNMS exports differs
 * between releases, and depending on none keeps one build loadable on all of them.
 */
public final class JsonWriter {

    private final StringBuilder sb = new StringBuilder(4096);
    private boolean needComma;

    public static String report(Report r) {
        final JsonWriter w = new JsonWriter();
        w.beginObject();
        w.name("query").beginObject()
                .field("range", r.rangeKey())
                .field("from", r.from().toEpochMilli())
                .field("to", r.to().toEpochMilli())
                .field("grouping", r.grouping().name().toLowerCase())
                .field("scope", r.scope() == Report.Scope.GENERIC ? "generic" : "all")
                .field("limit", r.limit())
                .field("bucketSeconds", r.bucketSeconds())
                .endObject();
        w.name("totals").beginObject()
                .field("events", r.totalEvents())
                .field("distinctMessages", r.distinctMessages())
                .field("groups", r.groupCount())
                .field("sources", r.sourceCount())
                .field("eventsInTopGroups", r.eventsInTopGroups())
                .field("truncated", r.truncated())
                .field("maxRows", r.maxRows())
                .field("queryMs", r.queryMs())
                .field("cached", r.cached())
                .field("generatedAt", r.generatedAt().toEpochMilli())
                .endObject();
        w.name("bucketStarts").beginArray();
        for (Long b : r.bucketStarts()) {
            w.value(b);
        }
        w.endArray();
        w.name("sourceColumns").beginArray();
        for (Report.Source s : r.sourceColumns()) {
            source(w, s);
        }
        w.endArray();
        w.name("groups").beginArray();
        for (Report.Group g : r.groups()) {
            w.beginObject()
                    .field("rank", g.rank())
                    .field("key", g.key())
                    .field("sample", g.sample())
                    .name("example").beginObject()
                    .field("eventId", g.exampleEventId())
                    .field("process", g.example() == null ? null : g.example().process())
                    .field("facility", g.example() == null ? null : g.example().facility())
                    .field("severity", g.example() == null ? null : g.example().severity())
                    .endObject()
                    .field("count", g.count())
                    .field("percent", g.percent())
                    .field("variants", g.variants())
                    .field("sources", g.sources())
                    .field("firstSeen", g.firstSeen())
                    .field("lastSeen", g.lastSeen());
            w.name("severities");
            counts(w, g.severities());
            w.name("facilities");
            counts(w, g.facilities());
            w.name("otherUeis");
            counts(w, g.otherUeis());
            w.name("series").beginArray();
            for (long v : g.series()) {
                w.value(v);
            }
            w.endArray();
            w.name("sourceCounts").beginArray();
            for (long v : g.sourceCounts()) {
                w.value(v);
            }
            w.endArray();
            w.name("topSources").beginArray();
            for (Report.Source s : g.topSources()) {
                source(w, s);
            }
            w.endArray();
            w.endObject();
        }
        w.endArray();
        w.endObject();
        return w.toString();
    }

    /** A message search: the query, what was searched and the best matches. */
    public static String search(MessageSearch.Result r, Snapshot snap, String rangeKey, Report.Scope scope, boolean cached) {
        final JsonWriter w = new JsonWriter();
        w.beginObject();
        w.name("query").beginObject()
                .field("text", r.query())
                .field("range", rangeKey)
                .field("from", snap.from().toEpochMilli())
                .field("to", snap.to().toEpochMilli())
                .field("scope", scope == Report.Scope.GENERIC ? "generic" : "all")
                .endObject();
        w.field("words", r.words());
        w.field("messagesSearched", r.messagesSearched());
        w.field("matched", r.matched());
        w.field("truncated", snap.truncated());
        w.field("cached", cached);
        w.name("hits").beginArray();
        for (MessageSearch.Hit h : r.hits()) {
            w.beginObject()
                    .field("match", h.match().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'))
                    .field("score", h.score())
                    .field("message", h.message())
                    .field("pattern", h.pattern())
                    .field("count", h.count())
                    .field("firstSeen", h.firstSeen())
                    .field("lastSeen", h.lastSeen())
                    .field("sources", h.sources());
            w.name("topSources").beginArray();
            for (Report.Source s : h.topSources()) {
                source(w, s);
            }
            w.endArray();
            w.name("severities");
            counts(w, h.severities());
            w.name("otherUeis");
            counts(w, h.otherUeis());
            w.endObject();
        }
        w.endArray();
        w.endObject();
        return w.toString();
    }

    public static String error(String code, String message) {
        return new JsonWriter().beginObject().field("error", code).field("message", message).endObject().toString();
    }

    private static void source(JsonWriter w, Report.Source s) {
        w.beginObject()
                .field("key", s.key())
                .field("nodeId", s.nodeId())
                .field("label", s.displayName())
                .field("ipAddr", s.ipAddr())
                .field("count", s.count())
                .endObject();
    }

    private static void counts(JsonWriter w, Map<String, Long> counts) {
        w.beginObject();
        counts.forEach(w::field);
        w.endObject();
    }

    // --- minimal streaming writer -------------------------------------------------------------

    public JsonWriter beginObject() { separate(); sb.append('{'); needComma = false; return this; }
    public JsonWriter endObject() { sb.append('}'); needComma = true; return this; }
    public JsonWriter beginArray() { separate(); sb.append('['); needComma = false; return this; }
    public JsonWriter endArray() { sb.append(']'); needComma = true; return this; }

    public JsonWriter name(String name) {
        separate();
        string(name);
        sb.append(':');
        needComma = false;
        return this;
    }

    public JsonWriter field(String name, Object value) {
        name(name);
        return value(value);
    }

    public JsonWriter value(Object value) {
        if (value instanceof List<?> list) {
            beginArray();
            list.forEach(this::value);
            return endArray();
        }
        separate();
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            sb.append(value);
        } else if (value instanceof Double d) {
            sb.append(d.isNaN() || d.isInfinite() ? "0" : String.format(java.util.Locale.ROOT, "%.4f", d));
        } else {
            string(value.toString());
        }
        needComma = true;
        return this;
    }

    private void separate() {
        if (needComma) {
            sb.append(',');
        }
    }

    private void string(String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '<' -> sb.append("\\u003c"); // never let a message close a <script> if embedded
                default -> {
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    @Override
    public String toString() {
        return sb.toString();
    }
}
