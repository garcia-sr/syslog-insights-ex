package org.opennms.plugins.sysloginsightsex.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender.StoredSyslog;
import org.opennms.plugins.sysloginsightsex.definition.SyslogTestSender.TestEvent;

class SyslogTestSenderTest {
    static final String UEI = "uei.opennms.org/syslog/custom/sec/IPACCESSLOGP";
    static final String MESSAGE = "list 101 denied tcp 10.102.30.147(9337) -> 172.130.99.69(3389), 1 packet";

    @TempDir
    Path etc;

    final AtomicLong now = new AtomicLong(1_000_000);
    final List<String> sent = new ArrayList<>();
    final List<InetSocketAddress> targets = new ArrayList<>();
    final Map<Long, StoredSyslog> stored = new HashMap<>();
    /** What the fake database answers once a message was sent: built from the sent line's tag. */
    java.util.function.Function<String, TestEvent> received;
    int pollsUntilSeen = 2;
    int polls;
    SyslogTestSender sender;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(etc.resolve("syslog"));
        syslogdConfig("syslog-port=\"10599\"");
        rules("""
                <ueiMatch><process-match expression="^%SEC-6-IPACCESSLOGP$"/>
                  <match type="regex" expression="^list (\\d+) denied [A-Za-z]+ (\\S+)\\(\\d+\\) -> (\\S+)\\((\\d+)\\), .*$"/>
                  <uei>uei.opennms.org/syslog/custom/sec/IPACCESSLOGP</uei></ueiMatch>""");
        stored.put(42L, new StoredSyslog(42, "uei.opennms.org/syslogd/local7/Notice", MESSAGE, "%SEC-6-IPACCESSLOGP", "local7", "Notice"));
        received = tag -> new TestEvent(1001, UEI, "ACL 101 denied", 4, 1, "localhost", 77, MESSAGE, "%SEC-6-IPACCESSLOGP");
        final SyslogTestSender.Events events = new SyslogTestSender.Events() {
            @Override
            public Optional<StoredSyslog> storedSyslog(long eventId) {
                return Optional.ofNullable(stored.get(eventId));
            }

            @Override
            public long maxEventId() {
                return 1000;
            }

            @Override
            public Optional<TestEvent> testEvent(String hostTag, long afterEventId) {
                assertEquals(1000, afterEventId);
                if (sent.isEmpty() || !sent.get(sent.size() - 1).contains(" " + hostTag + " ") || ++polls < pollsUntilSeen) {
                    return Optional.empty();
                }
                return Optional.ofNullable(received.apply(hostTag));
            }
        };
        sender = new SyslogTestSender(events, new SyslogRuleInstaller(etc),
                (data, target) -> { sent.add(new String(data, StandardCharsets.US_ASCII)); targets.add(target); },
                now::get, ms -> now.addAndGet(ms));
    }

    void syslogdConfig(String attributes) throws Exception {
        Files.writeString(etc.resolve("syslogd-configuration.xml"), """
                <?xml version="1.0"?>
                <syslogd-configuration>
                    <configuration %s parser="org.opennms.netmgt.syslogd.RadixTreeSyslogParser"/>
                    <import-file>syslog/SyslogInsightsEx.syslog.xml</import-file>
                </syslogd-configuration>
                """.formatted(attributes));
    }

    void rules(String ueiMatches) throws Exception {
        Files.writeString(etc.resolve("syslog/SyslogInsightsEx.syslog.xml"),
                "<syslogd-configuration-group><ueiList>" + ueiMatches + "</ueiList></syslogd-configuration-group>");
    }

    @Test
    void sendsOneCopyOfTheStoredMessageToTheLocalSyslogd() throws Exception {
        final SyslogTestSender.Result r = sender.send(UEI, 42, "admin");
        assertEquals(1, sent.size());
        final String line = sent.get(0);
        assertTrue(line.startsWith("<189>"), line); // local7 (23) * 8 + Notice (5)
        assertTrue(line.matches("<189>[A-Z][a-z]{2} [ 1-3][0-9] \\d\\d:\\d\\d:\\d\\d sx-test-[0-9a-f]{8} %SEC-6-IPACCESSLOGP: \\Q" + MESSAGE + "\\E"), line);
        assertTrue(targets.get(0).getAddress().isLoopbackAddress());
        assertEquals(10599, targets.get(0).getPort());
        assertEquals("received", r.status());
        assertTrue(r.exact());
        assertEquals(77, r.event().alarmId());
        assertEquals("syslog/SyslogInsightsEx.syslog.xml", r.sent().rule().file());
    }

    @Test
    void previewSendsNothing() throws Exception {
        final SyslogTestSender.Preview p = sender.preview(UEI, 42);
        assertTrue(p.line().endsWith(" sx-test-00000000 %SEC-6-IPACCESSLOGP: " + MESSAGE), p.line());
        assertTrue(sent.isEmpty());
    }

    @Test
    void oneTestEveryTenSeconds() throws Exception {
        sender.send(UEI, 42, "admin");
        final SyslogTestSender.Refused e = assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 42, "admin"));
        assertEquals(429, e.status());
        assertEquals(1, sent.size());
        now.addAndGet(SyslogTestSender.MIN_INTERVAL_MS);
        polls = 0;
        sender.send(UEI, 42, "admin");
        assertEquals(2, sent.size());
    }

    @Test
    void refusesWithoutAnInstalledRuleOrWhenTheRuleDoesNotMatch() throws Exception {
        assertEquals("no-rule", assertThrows(SyslogTestSender.Refused.class,
                () -> sender.send("uei.opennms.org/syslog/custom/other", 42, "admin")).code());
        rules("<ueiMatch><match type=\"regex\" expression=\"^something else$\"/><uei>" + UEI + "</uei></ueiMatch>");
        assertEquals("no-match", assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 42, "admin")).code());
        rules("<ueiMatch><hostname-match expression=\"^fw1$\"/><match type=\"substr\" expression=\"denied\"/><uei>" + UEI + "</uei></ueiMatch>");
        assertEquals("host-conditions", assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 42, "admin")).code());
        assertTrue(sent.isEmpty());
    }

    @Test
    void refusesMessagesItCannotSendSafely() {
        stored.put(43L, new StoredSyslog(43, "x", "line one\n<13>forged second line", null, "local7", "Notice"));
        stored.put(44L, new StoredSyslog(44, "x", "caf\u00e9 denied", null, "local7", "Notice"));
        stored.put(45L, new StoredSyslog(45, "x", "x".repeat(SyslogTestSender.MAX_MESSAGE + 1), null, "local7", "Notice"));
        stored.put(46L, new StoredSyslog(46, "x", MESSAGE, "proc name: x", "local7", "Notice"));
        stored.put(47L, new StoredSyslog(47, "x", MESSAGE, null, "nonsense", "Notice"));
        for (long id : new long[] {43, 44, 45, 46, 47}) {
            assertEquals("unsupported-message", assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, id, "admin")).code(), "event " + id);
        }
        assertEquals(404, assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 99, "admin")).status());
        assertEquals(400, assertThrows(SyslogTestSender.Refused.class, () -> sender.send("not a uei", 42, "admin")).status());
        assertTrue(sent.isEmpty());
    }

    @Test
    void neverSendsOffThisMachine() throws Exception {
        syslogdConfig("syslog-port=\"10599\" listen-address=\"203.0.113.9\"");
        assertEquals("no-syslogd", assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 42, "admin")).code());
        syslogdConfig("syslog-port=\"10599\" listen-address=\"syslog.example.com\"");
        assertEquals("no-syslogd", assertThrows(SyslogTestSender.Refused.class, () -> sender.send(UEI, 42, "admin")).code());
        assertTrue(sent.isEmpty());
        syslogdConfig("syslog-port=\"10599\" listen-address=\"0.0.0.0\"");
        sender.send(UEI, 42, "admin");
        assertTrue(targets.get(0).getAddress().isLoopbackAddress());
    }

    @Test
    void reportsAnotherUeiOrNothingReceived() throws Exception {
        received = tag -> new TestEvent(1001, "uei.opennms.org/syslogd/local7/Notice", "generic", 3, 1, "localhost", null, MESSAGE, "%SEC-6-IPACCESSLOGP");
        assertEquals("other-uei", sender.send(UEI, 42, "admin").status());
        now.addAndGet(SyslogTestSender.MIN_INTERVAL_MS);
        received = tag -> null;
        final SyslogTestSender.Result r = sender.send(UEI, 42, "admin");
        assertEquals("not-received", r.status());
        assertNull(r.event());
        assertFalse(r.exact());
    }

    @Test
    void lineFormat() {
        final ZonedDateTime t = ZonedDateTime.of(2026, 1, 5, 7, 8, 9, 0, ZoneId.of("UTC"));
        assertEquals("<13>Jan  5 07:08:09 host proc: msg", SyslogTestSender.line(13, t, "host", "proc", "msg"));
        assertEquals("<13>Jan  5 07:08:09 host msg", SyslogTestSender.line(13, t, "host", null, "msg"));
        assertEquals(3, SyslogTestSender.facilityCode("daemon"));
        assertEquals(3, SyslogTestSender.facilityCode("system"));
        assertEquals(23, SyslogTestSender.facilityCode("local7"));
    }
}
