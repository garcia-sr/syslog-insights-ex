package org.opennms.plugins.sysloginsightsex.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.opennms.plugins.sysloginsightsex.model.Report;

/**
 * Writes an Excel workbook (.xlsx) directly: an .xlsx file is a zip of a few XML files, and writing them by
 * hand avoids bundling Apache POI (≈15 MB and awkward to load in Karaf).
 *
 * <p>Sheets: Summary, Top messages, By node, Over time. Header rows are bold, frozen and filterable;
 * counts, percentages and dates are real numbers so they sort and sum in Excel.</p>
 */
public final class XlsxExporter {

    private static final int MAX_CELL_CHARS = 32_767;

    // Cell style indexes into styles.xml <cellXfs>.
    private static final int STYLE_HEADER = 1;
    private static final int STYLE_WRAP = 2;
    private static final int STYLE_NUMBER = 3;
    private static final int STYLE_PERCENT = 4;
    private static final int STYLE_DATE = 5;
    private static final int STYLE_TEXT = 6;

    private XlsxExporter() {
    }

    public static byte[] export(Report report, ZoneId zone) throws IOException {
        final List<ReportTables.Sheet> sheets = List.of(
                ReportTables.summary(report, zone),
                ReportTables.topMessages(report),
                ReportTables.byNode(report),
                ReportTables.overTime(report, zone));

        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes(sheets.size()));
            put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>\
                    </Relationships>""");
            put(zip, "xl/workbook.xml", workbook(sheets));
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels(sheets.size()));
            put(zip, "xl/styles.xml", STYLES);
            for (int i = 0; i < sheets.size(); i++) {
                put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheet(sheets.get(i), zone));
            }
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String contentTypes(int sheetCount) {
        final StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">\
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>\
                <Default Extension="xml" ContentType="application/xml"/>\
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>\
                <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""");
        for (int i = 1; i <= sheetCount; i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        return sb.append("</Types>").toString();
    }

    private static String workbook(List<ReportTables.Sheet> sheets) {
        final StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" \
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<sheet name=\"").append(xml(sheets.get(i).name())).append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        return sb.append("</sheets></workbook>").toString();
    }

    private static String workbookRels(int sheetCount) {
        final StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""");
        for (int i = 1; i <= sheetCount; i++) {
            sb.append("<Relationship Id=\"rId").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i).append(".xml\"/>");
        }
        sb.append("<Relationship Id=\"rId").append(sheetCount + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        return sb.append("</Relationships>").toString();
    }

    private static String sheet(ReportTables.Sheet sheet, ZoneId zone) {
        final StringBuilder sb = new StringBuilder(8192);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        if (sheet.freezeHeader()) {
            sb.append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>");
        }
        sb.append("<cols>");
        for (int c = 0; c < sheet.widths().length; c++) {
            sb.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
                    .append("\" width=\"").append(sheet.widths()[c]).append("\" customWidth=\"1\"/>");
        }
        sb.append("</cols><sheetData>");

        sb.append("<row r=\"1\">");
        for (int c = 0; c < sheet.headers().size(); c++) {
            inlineString(sb, ref(c, 1), sheet.headers().get(c), STYLE_HEADER);
        }
        sb.append("</row>");

        int r = 2;
        for (List<ReportTables.Cell> row : sheet.rows()) {
            sb.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < row.size(); c++) {
                final ReportTables.Cell cell = row.get(c);
                final String ref = ref(c, r);
                switch (cell.kind()) {
                    case NUMBER -> number(sb, ref, ((Number) cell.value()).toString(), STYLE_NUMBER);
                    case PERCENT -> number(sb, ref, String.format(Locale.ROOT, "%.6f", (Double) cell.value()), STYLE_PERCENT);
                    case DATE -> number(sb, ref, excelDate((Long) cell.value(), zone), STYLE_DATE);
                    case WRAP -> inlineString(sb, ref, (String) cell.value(), STYLE_WRAP);
                    default -> inlineString(sb, ref, (String) cell.value(), STYLE_TEXT);
                }
            }
            sb.append("</row>");
            r++;
        }
        sb.append("</sheetData>");
        if (sheet.freezeHeader() && !sheet.rows().isEmpty()) {
            sb.append("<autoFilter ref=\"A1:").append(ref(sheet.headers().size() - 1, r - 1)).append("\"/>");
        }
        return sb.append("</worksheet>").toString();
    }

    private static void inlineString(StringBuilder sb, String ref, String text, int style) {
        sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                .append(xml(text)).append("</t></is></c>");
    }

    private static void number(StringBuilder sb, String ref, String value, int style) {
        sb.append("<c r=\"").append(ref).append("\" s=\"").append(style).append("\"><v>").append(value).append("</v></c>");
    }

    /** Excel stores dates as days since 1899-12-30 in local time, with no zone. */
    static String excelDate(long epochMs, ZoneId zone) {
        final long offsetMs = zone.getRules().getOffset(Instant.ofEpochMilli(epochMs)).getTotalSeconds() * 1000L;
        return String.format(Locale.ROOT, "%.8f", (epochMs + offsetMs) / 86_400_000.0 + 25_569.0);
    }

    /** Zero-based column, one-based row to "A1" notation. */
    static String ref(int col, int row) {
        final StringBuilder letters = new StringBuilder();
        int c = col + 1;
        while (c > 0) {
            final int rem = (c - 1) % 26;
            letters.insert(0, (char) ('A' + rem));
            c = (c - 1) / 26;
        }
        return letters.append(row).toString();
    }

    /** Escapes XML and drops characters XML 1.0 forbids (devices do send control characters). */
    static String xml(String s) {
        if (s == null) {
            return "";
        }
        final String v = s.length() > MAX_CELL_CHARS ? s.substring(0, MAX_CELL_CHARS) : s;
        final StringBuilder sb = new StringBuilder(v.length() + 16);
        for (int i = 0; i < v.length(); i++) {
            final char ch = v.charAt(i);
            switch (ch) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                default -> {
                    if (ch == 0x9 || ch == 0xA || ch == 0xD || (ch >= 0x20 && ch <= 0xFFFD && ch != 0xFFFE)) {
                        if (Character.isHighSurrogate(ch) && (i + 1 >= v.length() || !Character.isLowSurrogate(v.charAt(i + 1)))) {
                            continue;
                        }
                        if (Character.isLowSurrogate(ch) && (i == 0 || !Character.isHighSurrogate(v.charAt(i - 1)))) {
                            continue;
                        }
                        sb.append(ch);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static final String STYLES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">\
            <numFmts count="2"><numFmt numFmtId="164" formatCode="0.0%"/><numFmt numFmtId="165" formatCode="yyyy-mm-dd hh:mm:ss"/></numFmts>\
            <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts>\
            <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>\
            <fill><patternFill patternType="solid"><fgColor rgb="FF131736"/><bgColor indexed="64"/></patternFill></fill></fills>\
            <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>\
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>\
            <cellXfs count="7">\
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>\
            <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>\
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>\
            <xf numFmtId="3" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="top"/></xf>\
            <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="top"/></xf>\
            <xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="top"/></xf>\
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top"/></xf>\
            </cellXfs>\
            <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>\
            </styleSheet>""";
}
