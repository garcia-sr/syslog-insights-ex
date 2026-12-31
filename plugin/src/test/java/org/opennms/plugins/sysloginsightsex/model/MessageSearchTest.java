package org.opennms.plugins.sysloginsightsex.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class MessageSearchTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-01-02T00:00:00Z");
    private static final String NOTICE = "uei.opennms.org/syslogd/local7/Notice";
    private static final String ERROR = "uei.opennms.org/syslogd/local7/Error";

    private static Snapshot snapshot() {
        final Snapshot s = new Snapshot(FROM, TO, 3600);
        final long b = FROM.getEpochSecond() / 3600;
        final long t = FROM.toEpochMilli();
        s.addRow("%LINK-3-UPDOWN: Interface GigabitEthernet1/0/21, changed state to up", NOTICE, 1, "10.0.0.1", b, 40, t, t + 1000, 101);
        s.addRow("%LINK-3-UPDOWN: Interface GigabitEthernet1/0/21, changed state to up", ERROR, 2, "10.0.0.2", b + 1, 5, t + 3_600_000, t + 3_700_000, 102);
        s.addRow("%LINK-3-UPDOWN: Interface GigabitEthernet1/0/7, changed state to down", NOTICE, 1, "10.0.0.1", b, 30, t, t + 2000, 103);
        s.addRow("%SEC-6-IPACCESSLOGP: list 101 denied tcp 10.102.30.147(9337) -> 172.130.99.69(3389), 1 packet", NOTICE, 3, "10.0.0.3", b, 12, t, t + 3000, 104);
        s.addRow("kernel: eth0: link up, 1000 Mbps, full duplex", NOTICE, 2, "10.0.0.2", b, 8, t, t + 4000, 105);
        s.addRow("sshd: session opened for user admin", NOTICE, null, "192.0.2.50", b, 3, t, t + 5000, 106);
        s.putNodeLabel(1, "core-sw1");
        return s;
    }

    private static MessageSearch.Result search(String q) {
        return MessageSearch.search(snapshot(), q, 100);
    }

    private static List<String> matches(MessageSearch.Result r) {
        return r.hits().stream().map(h -> h.match().name()).collect(Collectors.toList());
    }

    @Test
    void exactMatchComesFirstAndIgnoresCaseAndSpaces() {
        final MessageSearch.Result r = search("  %link-3-updown:  Interface GigabitEthernet1/0/21, changed state to UP ");
        assertEquals(MessageSearch.Match.EXACT, r.hits().get(0).match());
        assertEquals(45, r.hits().get(0).count(), "rows of the same message are added up");
        assertEquals(2, r.hits().get(0).sources());
        assertEquals(List.of("Error", "Notice"), List.copyOf(r.hits().get(0).severities().keySet()));
        // the "down" message shares most words
        assertEquals(MessageSearch.Match.SOME_WORDS, r.hits().get(1).match());
    }

    @Test
    void partOfAMessage() {
        final MessageSearch.Result ip = search("10.102.30.147");
        assertEquals(1, ip.matched());
        assertEquals(MessageSearch.Match.CONTAINS, ip.hits().get(0).match());

        final MessageSearch.Result iface = search("GigabitEthernet1/0/21");
        assertEquals(1, iface.matched());

        final MessageSearch.Result broad = search("GigabitEthernet");
        assertEquals(2, broad.matched());
        assertEquals(List.of("CONTAINS", "CONTAINS"), matches(broad));
    }

    @Test
    void messagePastedWithItsSyslogHeader() {
        final MessageSearch.Result r = search("<189>Jan 12 10:01:02 core-sw1 kernel: eth0: link up, 1000 Mbps, full duplex");
        assertEquals(MessageSearch.Match.WITHIN, r.hits().get(0).match());
        assertTrue(r.hits().get(0).message().startsWith("kernel: eth0"));
    }

    @Test
    void sameMessageWithOtherValues() {
        final MessageSearch.Result r = search("%SEC-6-IPACCESSLOGP: list 120 denied tcp 192.0.2.1(1234) -> 198.51.100.7(22), 3 packets");
        assertEquals(MessageSearch.Match.PATTERN, r.hits().get(0).match());
    }

    @Test
    void wordsInAnyOrder() {
        final MessageSearch.Result all = search("state down GigabitEthernet1/0/7");
        assertEquals(MessageSearch.Match.ALL_WORDS, all.hits().get(0).match());
        assertTrue(all.hits().get(0).message().contains("1/0/7"));

        final MessageSearch.Result some = search("denied udp 172.130.99.69");
        assertEquals(MessageSearch.Match.SOME_WORDS, some.hits().get(0).match());
    }

    @Test
    void senderAddressOrNodeLabel() {
        // a sender that is not a node is known by its IP address
        final MessageSearch.Result byIp = search("192.0.2.50");
        assertEquals(List.of("SENDER"), matches(byIp));
        // a node is known by its label (its IP address is not part of the stored rows)
        assertEquals(0, search("10.0.0.3").matched());
        final MessageSearch.Result byLabel = search("CORE-SW1");
        assertEquals(2, byLabel.matched());
        assertTrue(matches(byLabel).stream().allMatch("SENDER"::equals));
    }

    @Test
    void nothingAndEmpty() {
        assertEquals(0, search("no such text anywhere").matched());
        assertEquals(0, search("   ").matched());
        assertEquals(2, MessageSearch.search(snapshot(), "GigabitEthernet", 1).matched(), "matched counts all, hits are limited");
        assertEquals(1, MessageSearch.search(snapshot(), "GigabitEthernet", 1).hits().size());
    }
}
