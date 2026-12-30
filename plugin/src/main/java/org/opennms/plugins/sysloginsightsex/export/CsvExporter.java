package org.opennms.plugins.sysloginsightsex.export;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.opennms.plugins.sysloginsightsex.model.Report;

/** CSV of the top-messages table; opens directly in Excel, LibreOffice and Google Sheets. */
public final class CsvExporter {

    private CsvExporter() {
    }

    public static byte[] export(Report report, ZoneId zone) {
        final DateTimeFormatter dates = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone);
        final ReportTables.Sheet sheet = ReportTables.topMessages(report);
        final StringBuilder sb = new StringBuilder();
        // Byte order mark: without it Excel reads UTF-8 as the local code page and mangles accents.
        sb.append('﻿');
        line(sb, sheet.headers());
        for (List<ReportTables.Cell> row : sheet.rows()) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                final ReportTables.Cell cell = row.get(i);
                final String text = switch (cell.kind()) {
                    case DATE -> dates.format(Instant.ofEpochMilli((Long) cell.value()));
                    case PERCENT -> String.format(Locale.ROOT, "%.2f%%", ((Double) cell.value()) * 100);
                    default -> String.valueOf(cell.value());
                };
                sb.append(escape(text, cell.kind() == ReportTables.Kind.TEXT || cell.kind() == ReportTables.Kind.WRAP));
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder sb, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escape(values.get(i), true));
        }
        sb.append("\r\n");
    }

    /**
     * Quotes per RFC 4180. Text that starts with = + - @ (or a tab/CR) is prefixed with a quote mark:
     * syslog text comes from devices, and a message such as {@code =HYPERLINK(...)} must not become a
     * live formula when the file is opened in a spreadsheet.
     */
    static String escape(String value, boolean isText) {
        String v = value == null ? "" : value;
        if (isText && !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            v = '"' + v.replace("\"", "\"\"") + '"';
        }
        return v;
    }
}
