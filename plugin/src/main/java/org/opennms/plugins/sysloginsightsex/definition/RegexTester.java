package org.opennms.plugins.sysloginsightsex.definition;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.opennms.plugins.sysloginsightsex.model.MessageMasker;
import org.opennms.plugins.sysloginsightsex.model.Snapshot;

/**
 * Runs a candidate rule against the distinct messages of a report snapshot, the way Syslogd would
 * ({@code Pattern.compile(expression, MULTILINE)} and {@code find()} on the message text), and measures
 * how long it takes. A slow expression is stopped instead of tying up the server.
 */
public final class RegexTester {

    public static final int MAX_SAMPLES = 5;
    private static final long PER_MESSAGE_LIMIT_NS = 50_000_000L;   // 50 ms for one message is pathological
    private static final long TOTAL_LIMIT_NS = 5_000_000_000L;      // never spend more than 5 s on a test

    public record Sample(String message, long events, List<String> groups) {
    }

    public record Result(int groupCount,
                         int messagesChecked, int messagesTotal, long eventsTotal,
                         int matchedMessages, long matchedEvents,
                         int patternMessages, long patternEvents, int patternMatchedMessages, long patternMatchedEvents,
                         int outsideMatchedMessages, long outsideMatchedEvents,
                         double avgMicros, double maxMicros, boolean stopped, String stopReason,
                         List<Sample> matches, List<Sample> patternMisses, List<Sample> outsideMatches) {
    }

    /** Thrown when the expression does not compile; the message says where and why. */
    public static class InvalidRegexException extends IllegalArgumentException {
        public InvalidRegexException(String message) {
            super(message);
        }
    }

    private RegexTester() {
    }

    public static Pattern compile(String regex) {
        if (regex == null || regex.isBlank()) {
            throw new InvalidRegexException("The regular expression is empty.");
        }
        try {
            return Pattern.compile(regex, Pattern.MULTILINE);
        } catch (PatternSyntaxException e) {
            throw new InvalidRegexException("The regular expression is not valid: " + e.getDescription()
                    + (e.getIndex() >= 0 ? " (at position " + e.getIndex() + ")" : "") + ".");
        }
    }

    /**
     * @param sample the example message of the row the rule is built for; messages with the same pattern
     *               are expected to match, so misses among them are reported
     */
    public static Result test(Snapshot snap, String regex, String sample) {
        final Pattern pattern = compile(regex);
        final int messageCount = snap.messageCount();
        final long[] events = new long[messageCount];
        for (int row = 0; row < snap.size(); row++) {
            events[snap.rowMessage(row)] += snap.rowCount(row);
        }
        final int[] patternOf = snap.patternOfMessage();
        final int target = sample == null ? -1 : snap.patterns().indexOf(MessageMasker.mask(sample));

        long eventsTotal = 0;
        int matched = 0;
        long matchedEvents = 0;
        int patternMessages = 0;
        long patternEvents = 0;
        int patternMatched = 0;
        long patternMatchedEvents = 0;
        int outside = 0;
        long outsideEvents = 0;
        final List<Sample> matches = new ArrayList<>();
        final List<Sample> misses = new ArrayList<>();
        final List<Sample> outsideSamples = new ArrayList<>();
        long totalNs = 0;
        long maxNs = 0;
        int checked = 0;
        String stopReason = null;
        final long start = System.nanoTime();

        for (int i = 0; i < messageCount; i++) {
            final String message = snap.message(i);
            final long t0 = System.nanoTime();
            final boolean found;
            final Matcher m;
            try {
                m = pattern.matcher(new Deadline(message, Math.min(t0 + PER_MESSAGE_LIMIT_NS, start + TOTAL_LIMIT_NS)));
                found = m.find();
            } catch (Deadline.Expired e) {
                stopReason = System.nanoTime() - start >= TOTAL_LIMIT_NS
                        ? "The test stopped after 5 seconds."
                        : "One message took more than 50 ms to check. The expression backtracks too much; make the variable parts more specific.";
                break;
            }
            final long ns = System.nanoTime() - t0;
            totalNs += ns;
            maxNs = Math.max(maxNs, ns);
            checked++;
            eventsTotal += events[i];
            final boolean inPattern = patternOf[i] == target;
            if (inPattern) {
                patternMessages++;
                patternEvents += events[i];
            }
            if (found) {
                matched++;
                matchedEvents += events[i];
                if (matches.size() < MAX_SAMPLES) {
                    final List<String> groups = new ArrayList<>();
                    for (int g = 1; g <= m.groupCount(); g++) {
                        groups.add(m.group(g));
                    }
                    matches.add(new Sample(message, events[i], groups));
                }
                if (inPattern) {
                    patternMatched++;
                    patternMatchedEvents += events[i];
                } else {
                    outside++;
                    outsideEvents += events[i];
                    if (outsideSamples.size() < MAX_SAMPLES) {
                        outsideSamples.add(new Sample(message, events[i], List.of()));
                    }
                }
            } else if (inPattern && misses.size() < MAX_SAMPLES) {
                misses.add(new Sample(message, events[i], List.of()));
            }
        }
        return new Result(pattern.matcher("").groupCount(), checked, messageCount, eventsTotal, matched, matchedEvents,
                patternMessages, patternEvents, patternMatched, patternMatchedEvents, outside, outsideEvents,
                checked == 0 ? 0 : totalNs / 1000.0 / checked, maxNs / 1000.0, stopReason != null, stopReason,
                matches, misses, outsideSamples);
    }

    /** A message that gives up when its time is over, so a runaway expression cannot hang the thread. */
    static final class Deadline implements CharSequence {
        static final class Expired extends RuntimeException {
            Expired() {
                super(null, null, false, false);
            }
        }

        private final String s;
        private final long deadline;
        private int calls;

        Deadline(String s, long deadline) {
            this.s = s;
            this.deadline = deadline;
        }

        @Override
        public char charAt(int index) {
            if ((++calls & 0x3FF) == 0 && System.nanoTime() > deadline) {
                throw new Expired();
            }
            return s.charAt(index);
        }

        @Override
        public int length() {
            return s.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return s.subSequence(start, end);
        }

        @Override
        public String toString() {
            return s;
        }
    }
}
