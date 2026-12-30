package org.opennms.plugins.sysloginsightsex.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class ReportBuilderTest {

    private static final Instant FROM = Instant.parse("2026-12-29T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-29T03:00:00Z");
    private static final String NOTICE = "uei.opennms.org/syslogd/local7/Notice";
    private static final String ERROR = "uei.opennms.org/syslogd/local7/Error";

    private Snapshot snapshot() {
        final Snapshot s = new Snapshot(FROM, TO, 3600);
        final long b0 = FROM.getEpochSecond() / 3600;
        final long t = FROM.toEpochMilli();
        s.putNodeLabel(1, "core-sw-1");
        s.addRow("Interface Gi0/1 changed state to down", NOTICE, 1, "10.0.0.1", b0, 40, t, t + 1000, 101);
        s.addRow("Interface Gi0/2 changed state to down", NOTICE, 2, "10.0.0.2", b0 + 1, 35, t + 3_600_000, t + 3_700_000, 205);
        s.addRow("Interface Gi0/2 changed state to down", ERROR, 2, "10.0.0.2", b0 + 2, 5, t + 7_200_000, t + 7_300_000, 203);
        s.addRow("Config saved", "uei.opennms.org/custom/ConfigSaved", null, "192.168.9.9", b0, 50, t, t + 10, 300);
        return s;
    }

    @Test
    void patternGroupingMergesSimilarMessages() {
        final Report r = ReportBuilder.build(snapshot(), "custom", Report.Grouping.PATTERN, Report.Scope.ALL_SYSLOG, 10, 500_000, false);
        assertEquals(130, r.totalEvents());
        assertEquals(3, r.distinctMessages());
        assertEquals(2, r.groupCount());

        final Report.Group top = r.groups().get(0);
        assertEquals("Interface <IF> changed state to down", top.key());
        assertEquals(80, top.count());
        assertEquals(2, top.variants());
        assertEquals(2, top.sources());
        // The most frequent raw message represents the group.
        assertEquals("Interface Gi0/1 changed state to down", top.sample());
        assertArrayEquals(new long[]{40, 35, 5, 0}, top.series());
        assertEquals(75L, top.severities().get("Notice"));
        assertEquals(5L, top.severities().get("Error"));
        // Severities are ordered most severe first.
        assertEquals("Error", top.severities().keySet().iterator().next());

        final Report.Group second = r.groups().get(1);
        assertEquals("Config saved", second.key());
        assertEquals(50L, second.otherUeis().get("uei.opennms.org/custom/ConfigSaved"));
        assertEquals("192.168.9.9", second.topSources().get(0).displayName());
    }

    @Test
    void groupsCarryTheirExampleEventAndItsSyslogFields() {
        final Snapshot snap = snapshot();
        Report r = ReportBuilder.build(snap, "custom", Report.Grouping.EXACT, Report.Scope.ALL_SYSLOG, 10, 500_000, false);
        final Report.Group gi02 = r.groups().stream().filter(g -> g.key().contains("Gi0/2")).findFirst().orElseThrow();
        // Lowest event id across all rows of the sample message.
        assertEquals(203, gi02.exampleEventId());
        assertEquals(null, gi02.example());

        snap.putExample(203, new Snapshot.Example("%LINK-3-UPDOWN", "local7", "Error"));
        r = ReportBuilder.build(snap, "custom", Report.Grouping.EXACT, Report.Scope.ALL_SYSLOG, 10, 500_000, false);
        final Report.Group again = r.groups().stream().filter(g -> g.key().contains("Gi0/2")).findFirst().orElseThrow();
        assertEquals("%LINK-3-UPDOWN", again.example().process());
        assertEquals("local7", again.example().facility());
    }

    @Test
    void exactGroupingKeepsMessagesApart() {
        final Report r = ReportBuilder.build(snapshot(), "custom", Report.Grouping.EXACT, Report.Scope.ALL_SYSLOG, 10, 500_000, false);
        assertEquals(3, r.groupCount());
        assertEquals("Config saved", r.groups().get(0).key());
        assertEquals(50, r.groups().get(0).count());
    }

    @Test
    void limitKeepsTopGroupsButTotalsCoverEverything() {
        final Report r = ReportBuilder.build(snapshot(), "custom", Report.Grouping.EXACT, Report.Scope.ALL_SYSLOG, 1, 500_000, false);
        assertEquals(1, r.groups().size());
        assertEquals(130, r.totalEvents());
        assertEquals(50, r.eventsInTopGroups());
    }

    @Test
    void sourceColumnsUseNodeLabels() {
        final Report r = ReportBuilder.build(snapshot(), "custom", Report.Grouping.PATTERN, Report.Scope.ALL_SYSLOG, 10, 500_000, false);
        assertTrue(r.sourceColumns().stream().anyMatch(s -> "core-sw-1".equals(s.displayName())));
        assertTrue(r.sourceColumns().stream().anyMatch(s -> "Node 2".equals(s.displayName())));
    }

    @Test
    void timeRanges() {
        final Instant now = Instant.parse("2026-12-29T12:00:00Z");
        assertEquals(now.minusSeconds(86400), TimeRange.parse("24h", null, null, now).from());
        assertTrue(TimeRange.parse("all", null, null, now).isEverything());
        assertThrows(IllegalArgumentException.class, () -> TimeRange.parse("custom", null, null, now));
        assertThrows(IllegalArgumentException.class, () -> TimeRange.parse("bogus", null, null, now));
        assertEquals(3600, TimeRange.bucketSecondsFor(now.minusSeconds(86400), now));
        assertEquals(300, TimeRange.bucketSecondsFor(now.minusSeconds(3600), now));
    }
}
