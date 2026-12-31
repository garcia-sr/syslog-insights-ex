package org.opennms.plugins.sysloginsightsex.definition;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class EventXmlCheckerTest {

    /** The schema of the OpenNMS on the build server; schema tests are skipped where OpenNMS isn't installed. */
    private static final Path XSD = Path.of(System.getProperty("opennms.home", "/opt/opennms"), "share", "xsds", "eventconf.xsd");
    private static final String UEI = "uei.opennms.org/syslog/custom/sec/IPACCESSLOGP";

    private final EventXmlChecker checker = new EventXmlChecker(XSD);

    private static String event(String body) {
        return "<event xmlns=\"http://xmlns.opennms.org/xsd/eventconf\">\n"
                + "  <uei>" + UEI + "</uei>\n"
                + "  <event-label>Access list denied a connection</event-label>\n"
                + "  <descr>&lt;p&gt;Syslog message from %nodelabel%:&lt;/p&gt;&lt;p&gt;%parm[syslogmessage]%&lt;/p&gt;</descr>\n"
                + "  <logmsg dest=\"logndisplay\">list %parm[list]% denied</logmsg>\n"
                + "  <severity>Warning</severity>\n"
                + body
                + "</event>";
    }

    private List<String> check(String xml) {
        return checker.check(xml, UEI);
    }

    private static boolean mentions(List<String> problems, String text) {
        return problems.stream().anyMatch(p -> p.contains(text));
    }

    @Test
    void acceptsWhatTheBuilderWrites() {
        assumeTrue(Files.isReadable(XSD));
        assertTrue(check(event("")).isEmpty(), () -> check(event("")).toString());
        final String alarm = event("  <alarm-data reduction-key=\"%uei%:%dpname%:%nodeid%:%parm[list]%\" alarm-type=\"1\" auto-clean=\"false\"/>\n");
        assertTrue(check(alarm).isEmpty(), () -> check(alarm).toString());
        final String extra = event("  <operinstruct>Check the ACL on the firewall.</operinstruct>\n  <mouseovertext>ACL</mouseovertext>\n");
        assertTrue(check(extra).isEmpty(), () -> check(extra).toString());
    }

    @Test
    void schemaErrors() {
        assumeTrue(Files.isReadable(XSD));
        assertTrue(mentions(check(event("  <bogus>1</bogus>\n")), "Schema"));
        assertTrue(mentions(check(event("  <alarm-data alarm-type=\"1\" reduction-key=\"k\" color=\"red\"/>\n")), "Schema"));
    }

    @Test
    void notWellFormed() {
        assertTrue(mentions(check("<event xmlns=\"http://xmlns.opennms.org/xsd/eventconf\"><uei>x</event>"), "Invalid XML"));
        assertTrue(mentions(check("just text"), "Invalid XML"));
        assertTrue(mentions(check(""), "required"));
        assertTrue(mentions(check("<event>" + "x".repeat(EventXmlChecker.MAX_LENGTH) + "</event>"), "maximum size"));
    }

    @Test
    void noDoctypeOrEntities() {
        final String xxe = "<?xml version=\"1.0\"?><!DOCTYPE e [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + event("").replace("Access list denied a connection", "&x;");
        assertTrue(mentions(check(xxe), "Invalid XML"));
        final String bomb = "<!DOCTYPE e [<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;&a;\">]>" + event("");
        assertTrue(mentions(check(bomb), "Invalid XML"));
    }

    @Test
    void rootAndNamespace() {
        assertTrue(mentions(check("<events xmlns=\"http://xmlns.opennms.org/xsd/eventconf\"/>"), "root element must be <event"));
        assertTrue(mentions(check(event("").replace(" xmlns=\"http://xmlns.opennms.org/xsd/eventconf\"", "")), "root element must be <event"));
    }

    @Test
    void requiredOnceUeiAndSeverity() {
        assertTrue(mentions(check(event("").replace("  <severity>Warning</severity>\n", "")), "<severity> must appear exactly once"));
        assertTrue(mentions(check(event("  <event-label>Second</event-label>\n")), "<event-label> must appear exactly once (found 2)"));
        assertTrue(mentions(check(event("").replace("Warning", "Dangerous")), "<severity> must be one of"));
        assertTrue(mentions(checker.check(event(""), "uei.opennms.org/other"), "does not match the UEI field"));
        assertTrue(mentions(check(event("  <alarm-data reduction-key=\"k\" alarm-type=\"4\"/>\n")), "alarm-type must be"));
        assertTrue(mentions(check(event("  <alarm-data reduction-key=\" \" alarm-type=\"1\"/>\n")), "requires a reduction-key"));
    }

    @Test
    void refusesElementsThatRunThings() {
        for (String e : List.of("<autoaction>/bin/rm -rf /</autoaction>", "<script language=\"groovy\">x</script>",
                "<operaction menutext=\"x\">/bin/sh</operaction>", "<tticket>x</tticket>", "<forward>x</forward>")) {
            assertTrue(mentions(check(event("  " + e + "\n")), "is not allowed:"), e);
        }
        assertTrue(mentions(check(event("  <x:y xmlns:x=\"urn:other\"/>\n")), "not in the event configuration namespace"));
        assertTrue(mentions(check(event("  <?php echo 1 ?>\n")), "Processing instructions"));
    }

    @Test
    void refusesActiveHtml() {
        for (String descr : List.of(
                "&lt;script&gt;alert(1)&lt;/script&gt;",
                "<![CDATA[<script>alert(1)</script>]]>",
                "&lt;img src=x onerror=alert(1)&gt;",
                "&lt;a href=\"javascript:alert(1)\"&gt;x&lt;/a&gt;",
                "&lt;a href=\"jav&amp;#x61;script:alert(1)\"&gt;x&lt;/a&gt;",
                "&lt;a href=\"java&amp;#9;script:alert(1)\"&gt;x&lt;/a&gt;",
                "&lt;a href=\"java\tscript:alert(1)\"&gt;x&lt;/a&gt;",
                "&lt;iframe src=//evil&gt;",
                "&lt;svg onload=alert(1)&gt;",
                "&lt;div style=\"width:expression(alert(1))\"&gt;")) {
            assertFalse(check(event("").replaceFirst("<descr>.*</descr>", "<descr>" + java.util.regex.Matcher.quoteReplacement(descr) + "</descr>")).isEmpty(), descr);
        }
        assertTrue(mentions(check(event("").replace("list %parm[list]% denied", "&lt;script&gt;")), "<logmsg> contains HTML"));
        assertTrue(mentions(check(event("  <alarm-data reduction-key=\"&lt;script&gt;\" alarm-type=\"1\"/>\n")), "Attribute"));
    }

    @Test
    void harmlessTextIsFine() {
        assertFalse(EventXmlChecker.unsafe("<p>Interface %parm[ifName]% on %nodelabel% went down</p>"));
        assertFalse(EventXmlChecker.unsafe("Check the online status; see https://example.com/kb?x=1&y=2"));
        assertFalse(EventXmlChecker.unsafe("reason: connection reset, count = 3"));
        assertTrue(EventXmlChecker.unsafe("<b onmouseover=alert(1)>x</b>"));
    }
}
