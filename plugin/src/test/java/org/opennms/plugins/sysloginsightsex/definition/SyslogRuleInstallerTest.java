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
    void createsTheFileAndTheImportThenReplacesByUei() throws Exception {
        final SyslogRuleInstaller.Outcome first = installer.install(rule("uei.opennms.org/custom/a", "^Down (\\S+)$", "ifName"));
        assertTrue(first.fileCreated());
        assertTrue(first.importAdded());
        final String main = Files.readString(etc.resolve("syslogd-configuration.xml"));
        assertTrue(main.contains("<import-file>syslog/Custom.syslog.xml</import-file>\n</syslogd-configuration>"), main);

        installer.install(rule("uei.opennms.org/custom/b", "^Up (\\d+) & <x>$", "port"));
        final SyslogRuleInstaller.Outcome again = installer.install(rule("uei.opennms.org/custom/a", "^Down ([A-Za-z]+)$", "ifName"));
        assertTrue(again.ruleReplaced());
        assertFalse(again.importAdded());

        final String file = Files.readString(etc.resolve("syslog/Custom.syslog.xml"));
        assertEquals(2, file.split("<ueiMatch>", -1).length - 1, file);
        assertTrue(file.contains("expression=\"^Down ([A-Za-z]+)$\""), file);
        assertFalse(file.contains("(\\S+)"), file);
        assertTrue(file.contains("expression=\"^Up (\\d+) &amp; &lt;x&gt;$\""), file);
        assertTrue(file.contains("<process-match expression=\"^sshd$\"/>"));
        assertTrue(file.contains("<parameter-assignment matching-group=\"1\" parameter-name=\"port\"/>"));
        assertEquals(1, Files.readString(etc.resolve("syslogd-configuration.xml")).split("Custom.syslog.xml", -1).length - 1);
        assertEquals(List.of("uei.opennms.org/custom/a", "uei.opennms.org/custom/b"),
                installer.list().stream().filter(f -> f.name().equals("Custom")).findFirst().orElseThrow().ueis());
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
