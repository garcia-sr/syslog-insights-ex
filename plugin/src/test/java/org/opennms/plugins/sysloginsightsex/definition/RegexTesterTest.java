package org.opennms.plugins.sysloginsightsex.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;

class RegexTesterTest {
    private static final String UEI = "uei.opennms.org/syslogd/local7/Notice";

    private static Snapshot snapshot(String... messages) {
        final Instant from = Instant.parse("2026-12-29T00:00:00Z");
        final Snapshot s = new Snapshot(from, from.plusSeconds(3600), 3600);
        final long b = from.getEpochSecond() / 3600;
        long id = 1;
        for (String m : messages) {
            s.addRow(m, UEI, 1, "10.0.0.1", b, 10, from.toEpochMilli(), from.toEpochMilli(), id++);
        }
        return s;
    }

    @Test
    void countsMatchesInsideAndOutsideThePattern() {
        final Snapshot snap = snapshot(
                "Interface Gi0/1 changed state to down",
                "Interface Gi0/2 changed state to down",
                "Interface Gi0/3 changed state to up",
                "Interface Port-channel1 changed state to down, flapping");
        final RegexTester.Result r = RegexTester.test(snap, "^Interface ([A-Za-z][\\w./:-]*\\d) changed state to down", "Interface Gi0/9 changed state to down");
        assertEquals(1, r.groupCount());
        assertEquals(3, r.matchedMessages());
        assertEquals(30, r.matchedEvents());
        assertEquals(2, r.patternMessages());
        assertEquals(2, r.patternMatchedMessages());
        assertEquals(1, r.outsideMatchedMessages());
        assertEquals(List.of("Gi0/1"), r.matches().get(0).groups());
    }

    @Test
    void stopsRunawayExpressions() {
        final Snapshot snap = snapshot("a".repeat(28) + "!");
        final RegexTester.Result r = RegexTester.test(snap, "^(.*a){12}$", null);
        assertTrue(r.stopped());
    }

    @Test
    void rejectsInvalidExpressions() {
        assertThrows(RegexTester.InvalidRegexException.class, () -> RegexTester.compile("^(unclosed$"));
    }
}
