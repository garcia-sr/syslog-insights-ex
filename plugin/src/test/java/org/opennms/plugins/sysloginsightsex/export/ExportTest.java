package org.opennms.plugins.sysloginsightsex.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.opennms.plugins.sysloginsightsex.model.Report;
import org.opennms.plugins.sysloginsightsex.model.ReportBuilder;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;

class ExportTest {

    private static Report report() {
        final Instant from = Instant.parse("2026-12-29T00:00:00Z");
        final Snapshot s = new Snapshot(from, from.plusSeconds(3600), 300);
        final long b = from.getEpochSecond() / 300;
        // Hostile device text: a formula, quotes, commas, newline, XML metacharacters, a control character.
        s.addRow("=HYPERLINK(\"http://evil\",\"x\")", "uei.opennms.org/syslogd/user/Notice", 1, "10.0.0.1", b, 3,
                from.toEpochMilli(), from.toEpochMilli(), 1L);
        s.addRow("a, \"quoted\" <tag> & \u0007bell\nline2", "uei.opennms.org/syslogd/user/Error", null, "10.0.0.9", b, 2,
                from.toEpochMilli(), from.toEpochMilli(), 1L);
        return ReportBuilder.build(s, "1h", Report.Grouping.EXACT, Report.Scope.GENERIC, 25, 500_000, false);
    }

    @Test
    void csvIsQuotedAndDefusesFormulas() {
        final String csv = new String(CsvExporter.export(report(), ZoneId.of("UTC")), StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("﻿Rank,"));
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"http://evil\"\",\"\"x\"\")\""), csv);
        assertTrue(csv.contains("\"a, \"\"quoted\"\" <tag>"), csv);
        assertEquals("'-5", CsvExporter.escape("-5", true));
        assertEquals("-5", CsvExporter.escape("-5", false));
    }

    @Test
    void xlsxIsAWellFormedWorkbook() throws Exception {
        final byte[] bytes = XlsxExporter.export(report(), ZoneId.of("Europe/Madrid"));
        final Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        for (String name : new String[]{"[Content_Types].xml", "_rels/.rels", "xl/workbook.xml",
                "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet4.xml"}) {
            assertTrue(parts.containsKey(name), name);
            // Throws if any part is not well-formed XML.
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(parts.get(name)));
        }
        final String sheet2 = new String(parts.get("xl/worksheets/sheet2.xml"), StandardCharsets.UTF_8);
        assertTrue(sheet2.contains("Example process"), "process column present");
        assertTrue(sheet2.contains("&lt;tag&gt; &amp; bell"), "control character dropped, markup escaped");
        assertFalse(sheet2.contains("\u0007"));
    }

    @Test
    void cellReferences() {
        assertEquals("A1", XlsxExporter.ref(0, 1));
        assertEquals("Z9", XlsxExporter.ref(25, 9));
        assertEquals("AA2", XlsxExporter.ref(26, 2));
        assertEquals("BH10", XlsxExporter.ref(59, 10));
    }

    @Test
    void excelDatesAreLocalDays() {
        // 1970-01-01T00:00Z is day 25569; in Madrid (UTC+1 in winter) it is 01:00 that day.
        assertEquals("25569.04166667", XlsxExporter.excelDate(0, ZoneId.of("Europe/Madrid")));
    }
}
