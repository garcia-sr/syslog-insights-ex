package org.opennms.plugins.sysloginsightsex.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MessageTokenizerTest {

    /** Joins the segments the way the builder page does by default: variables captured or matched, the rest literal. */
    static String assemble(List<MessageTokenizer.Segment> segments) {
        final StringBuilder sb = new StringBuilder("^");
        for (MessageTokenizer.Segment s : segments) {
            if ("var".equals(s.type())) {
                sb.append(s.capture() ? "(" + s.regex() + ")" : "(?:" + s.regex() + ")");
            } else {
                sb.append(MessageTokenizer.escape(s.text()));
            }
        }
        return sb.append("$").toString();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "%LINK-3-UPDOWN: Interface GigabitEthernet1/0/24, changed state to down",
            "Failed password for root from 10.20.30.40 port 52214 ssh2",
            "Login failed from 192.168.1.10:51515",
            "Neighbor 2001:db8::1 Down BGP Notification sent",
            "Host 00:1a:2b:3c:4d:5e moved from port Te1/1/1 to Te1/1/2",
            "Host 001a.2b3c.4d5e flapping",
            "*Mar  1 00:01:02.123: %SYS-5-CONFIG_I: Configured from console",
            "2026-12-29T10:15:30.123Z session opened for user (uid=0)",
            "link eth0 down after 12:30:45",
            "Temperature 71.5 C exceeds threshold on core-sw-12",
            "Error code 0x8000ffff session 3f2a9c81e4b7d2a6 [id 1f0e8c2a-3b4d-4e5f-8a9b-0c1d2e3f4a5b]",
            "Interface ge-0/0/12.0 is down; peer 10.0.0.1/30 unreachable $ cost=+12 * ? | ^ {x}"
    })
    void everyPieceMatchesItsOwnTextAndTheWholeRuleMatchesTheMessage(String message) {
        final List<MessageTokenizer.Segment> segments = MessageTokenizer.tokenize(message);
        assertEquals(message, segments.stream().map(MessageTokenizer.Segment::text).collect(Collectors.joining()));
        for (MessageTokenizer.Segment s : segments) {
            if (s.regex() != null) {
                assertTrue(s.text().matches(s.regex()), s.kind() + " regex " + s.regex() + " does not match " + s.text());
            }
        }
        final String regex = assemble(segments);
        assertTrue(Pattern.compile(regex).matcher(message).find(), regex);
    }

    @Test
    void capturesTheRightValuesWithUsefulNames() {
        final List<MessageTokenizer.Segment> segments = MessageTokenizer.tokenize("Failed password for root from 10.20.30.40 port 52214 ssh2");
        final List<MessageTokenizer.Segment> vars = segments.stream().filter(s -> s.capture()).toList();
        assertEquals(List.of("ipAddress", "port"), vars.stream().map(MessageTokenizer.Segment::name).toList());
        final Matcher m = Pattern.compile(assemble(segments)).matcher("Failed password for root from 192.168.7.1 port 22 ssh2");
        assertTrue(m.find());
        assertEquals("192.168.7.1", m.group(1));
        assertEquals("22", m.group(2));
    }

    @Test
    void splitsAddressAndPort() {
        final List<MessageTokenizer.Segment> segments = MessageTokenizer.tokenize("Login failed from 192.168.1.10:51515");
        final List<String> kinds = segments.stream().filter(s -> "var".equals(s.type())).map(MessageTokenizer.Segment::kind).toList();
        assertEquals(List.of("IP", "NUM"), kinds);
    }

    @Test
    void namesAreUniqueAndAvoidSyslogdsOwnParameters() {
        final List<String> names = MessageTokenizer.tokenize("Host 00:1a:2b:3c:4d:5e moved from port Te1/1/1 to Te1/1/2 at 10:00:01").stream()
                .filter(s -> "var".equals(s.type())).map(MessageTokenizer.Segment::name).toList();
        assertEquals(List.of("macAddress", "ifName", "ifName2", "msgTime"), names);
    }

    @Test
    void timestampsAreMatchedButNotCapturedByDefault() {
        final MessageTokenizer.Segment time = MessageTokenizer.tokenize("*Mar  1 00:01:02.123: %SYS-5-CONFIG_I: Configured").stream()
                .filter(s -> "TIME".equals(s.kind())).findFirst().orElseThrow();
        assertEquals(false, time.capture());
        assertTrue("*Dec 31 23:59:59.999".matches(time.regex()), time.regex());
    }

    @Test
    void wordRegexesAreNarrow() {
        assertEquals("[A-Za-z]+", MessageTokenizer.wordRegex("root"));
        assertEquals("\\d+", MessageTokenizer.wordRegex("42"));
        assertEquals("[A-Za-z0-9-]+", MessageTokenizer.wordRegex("core-sw-12"));
        assertEquals("[A-Za-z0-9%-]+", MessageTokenizer.wordRegex("%LINK-3-UPDOWN"));
    }
}
