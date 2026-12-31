package org.opennms.plugins.sysloginsightsex.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SyslogRuleInstallerTest {

    @TempDir
    Path etc;
    SyslogRuleInstaller installer;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(etc.resolve("syslog"));
        Files.writeString(etc.resolve("syslogd-configuration.xml"), """
                <?xml version="1.0"?>
                <syslogd-configuration>
                    <configuration syslog-port="10514"/>
                    <!-- Custom syslog configs go here -->
                    <import-file>syslog/OpenSSH.syslog.xml</import-file>
                </syslogd-configuration>
                """);
        Files.writeString(etc.resolve("syslog/OpenSSH.syslog.xml"), "<syslogd-configuration-group><ueiList/></syslogd-configuration-group>");
        installer = new SyslogRuleInstaller(etc);
    }

    private static SyslogRuleInstaller.Rule rule(String uei, String regex, String... params) {
        return new SyslogRuleInstaller.Rule("Custom", uei, regex, "^sshd$", List.of(params));
    }

    @Test
    void createsTheFileAndTheImportThenAppendsOnlyAfterConfirmation() throws Exception {
        final SyslogRuleInstaller.Outcome first = installer.install(rule("uei.opennms.org/custom/a", "^Down (\\S+)$", "ifName"));
        assertTrue(first.fileCreated());
        assertTrue(first.importAdded());
        final String main = Files.readString(etc.resolve("syslogd-configuration.xml"));
        assertTrue(main.contains("<import-file>syslog/Custom.syslog.xml</import-file>\n</syslogd-configuration>"), main);

        installer.install(rule("uei.opennms.org/custom/b", "^Up (\\d+) & <x>$", "port"));
        final String before = Files.readString(etc.resolve("syslog/Custom.syslog.xml"));

        // Same UEI, different expression: refused until confirmed, and nothing is written meanwhile.
        final SyslogRuleInstaller.Rule other = rule("uei.opennms.org/custom/a", "^Down ([A-Za-z]+)$", "ifName");
        final SyslogRuleInstaller.ExistingRulesException e = assertThrows(SyslogRuleInstaller.ExistingRulesException.class, () -> installer.install(other));
        assertEquals(1, e.rules().size());
        final SyslogRuleInstaller.ExistingRule existing = e.rules().get(0);
        assertEquals("syslog/Custom.syslog.xml", existing.file());
        assertEquals("^Down (\\S+)$", existing.expression());
        assertEquals("^sshd$", existing.process());
        assertEquals(List.of("1=ifName"), existing.params());
        assertTrue(existing.managed());
        assertFalse(existing.identical());
        assertTrue(existing.before());
        assertEquals(before, Files.readString(etc.resolve("syslog/Custom.syslog.xml")));

        final SyslogRuleInstaller.Outcome again = installer.install(other, true);
        assertFalse(again.importAdded());

        final String file = Files.readString(etc.resolve("syslog/Custom.syslog.xml"));
        assertEquals(3, file.split("<ueiMatch>", -1).length - 1, file);
        assertTrue(file.indexOf("(\\S+)") < file.indexOf("^Up ") && file.indexOf("^Up ") < file.indexOf("([A-Za-z]+)"), file);
        assertTrue(file.contains("expression=\"^Up (\\d+) &amp; &lt;x&gt;$\""), file);
        assertTrue(file.contains("<process-match expression=\"^sshd$\"/>"));
        assertTrue(file.contains("<parameter-assignment matching-group=\"1\" parameter-name=\"port\"/>"));
        assertEquals(1, Files.readString(etc.resolve("syslogd-configuration.xml")).split("Custom.syslog.xml", -1).length - 1);
        assertEquals(List.of("uei.opennms.org/custom/a", "uei.opennms.org/custom/b", "uei.opennms.org/custom/a"),
                installer.list().stream().filter(f -> f.name().equals("Custom")).findFirst().orElseThrow().ueis());
    }

    @Test
    void refusesAnIdenticalRuleEvenWhenConfirmed() throws Exception {
        installer.install(rule("uei.opennms.org/custom/a", "^Down (\\S+)$", "ifName"));
        final String before = Files.readString(etc.resolve("syslog/Custom.syslog.xml"));
        for (boolean confirmed : new boolean[] {false, true}) {
            final SyslogRuleInstaller.ExistingRulesException e = assertThrows(SyslogRuleInstaller.ExistingRulesException.class,
                    () -> installer.install(rule("uei.opennms.org/custom/a", "^Down (\\S+)$", "ifName"), confirmed));
            assertTrue(e.rules().get(0).identical());
        }
        // A different parameter name is not identical.
        assertFalse(installer.findRules(rule("uei.opennms.org/custom/a", "^Down (\\S+)$", "port")).get(0).identical());
        assertEquals(before, Files.readString(etc.resolve("syslog/Custom.syslog.xml")));
    }

    @Test
    void findsRulesInFilesItDoesNotManageInSyslogdOrder() throws Exception {
        Files.writeString(etc.resolve("syslogd-configuration.xml"), """
                <?xml version="1.0"?>
                <syslogd-configuration>
                    <configuration syslog-port="10514"/>
                    <ueiList>
                        <ueiMatch><match type="substr" expression="first"/><uei>uei.opennms.org/custom/z</uei></ueiMatch>
                        <ueiMatch><match type="regex" expression="^x (\\d+)$"/><uei>uei.opennms.org/custom/a</uei></ueiMatch>
                    </ueiList>
                    <import-file>syslog/OpenSSH.syslog.xml</import-file>
                </syslogd-configuration>
                """);
        Files.writeString(etc.resolve("syslog/OpenSSH.syslog.xml"), """
                <syslogd-configuration-group><ueiList>
                    <ueiMatch><process-match expression="^sshd$"/><match type="regex" expression="^y$"/><uei>uei.opennms.org/custom/a</uei></ueiMatch>
                </ueiList></syslogd-configuration-group>""");
        final List<SyslogRuleInstaller.ExistingRule> found = installer.findRules(rule("uei.opennms.org/custom/a", "^Down$"));
        assertEquals(2, found.size());
        assertEquals("syslogd-configuration.xml", found.get(0).file());
        assertEquals(2, found.get(0).order());
        assertEquals("syslog/OpenSSH.syslog.xml", found.get(1).file());
        assertEquals(3, found.get(1).order());
        assertFalse(found.get(1).managed());
        assertTrue(found.get(1).before(), "Custom.syslog.xml is not imported yet, so it would come last");
        assertThrows(SyslogRuleInstaller.ExistingRulesException.class, () -> installer.install(rule("uei.opennms.org/custom/a", "^Down$")));
        assertTrue(installer.install(rule("uei.opennms.org/custom/a", "^Down$"), true).fileCreated());
        assertEquals("^y$", Files.readString(etc.resolve("syslog/OpenSSH.syslog.xml")).replaceAll("(?s).*expression=\"(\\^y\\$)\".*", "$1"));
    }

    @Test
    void neverTouchesFilesItDidNotCreate() {
        final SyslogRuleInstaller.Rule r = new SyslogRuleInstaller.Rule("OpenSSH", "uei.opennms.org/custom/a", "^x$", null, List.of());
        assertThrows(SyslogRuleInstaller.NotManagedException.class, () -> installer.install(r));
    }

    @Test
    void validatesInput() {
        assertThrows(IllegalArgumentException.class, () -> installer.install(new SyslogRuleInstaller.Rule("../evil", "uei.opennms.org/x", "^x$", null, List.of())));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)(b)$", "one")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a$", "one")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "process")));
        // Syslogd adds group1, group2, ... and messageid itself
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "group2")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "GROUP1")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "messageId")));
        // %parm[all]%, %parm[names-all]%, %parm[values-all]% are special tokens; dots break Elasticsearch fields
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "all")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "values-all")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "source.ip")));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("uei.opennms.org/x", "^(a)$", "a".repeat(65))));
        assertThrows(IllegalArgumentException.class, () -> installer.install(rule("not-a-uei", "^(a)$", "one")));
    }
}
