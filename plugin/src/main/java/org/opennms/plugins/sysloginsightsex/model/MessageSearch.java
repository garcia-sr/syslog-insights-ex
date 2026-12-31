package org.opennms.plugins.sysloginsightsex.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Finds the stored messages of a {@link Snapshot} that best match pasted text: a whole syslog message or any part
 * of one (an interface name, an IP address, a keyword). Runs in memory on the cached snapshot, so it never queries
 * the database itself.
 *
 * <p>Each distinct message gets the best of these match types, ranked in this order:
 * <ol>
 *   <li>{@link Match#EXACT}: the message equals the text (ignoring case and repeated spaces);</li>
 *   <li>{@link Match#CONTAINS}: the message contains the text;</li>
 *   <li>{@link Match#WITHIN}: the text contains the whole message (a message pasted with its syslog header);</li>
 *   <li>{@link Match#PATTERN}: the same message with other values (equal after {@link MessageMasker#mask});</li>
 *   <li>{@link Match#ALL_WORDS}: every word of the text appears in the message, in any order;</li>
 *   <li>{@link Match#SOME_WORDS}: at least half of the words appear;</li>
 *   <li>{@link Match#SENDER}: the text is the node label of the node that sent the message, or the IP address of
 *       a sender that is not a node.</li>
 * </ol>
 */
public final class MessageSearch {

    public static final int MAX_QUERY = 4000;

    public enum Match { EXACT, CONTAINS, WITHIN, PATTERN, ALL_WORDS, SOME_WORDS, SENDER }

    public record Hit(Match match, double score, String message, String pattern, long exampleEventId, long count,
                      long firstSeen, long lastSeen, int sources, List<Report.Source> topSources,
                      Map<String, Long> severities, Map<String, Long> otherUeis) {
    }

    public record Result(String query, List<String> words, int messagesSearched, int matched, List<Hit> hits) {
    }

    /** Word separators: keeps . : / - _ % @ so IP addresses, MACs, interface names and mnemonics stay whole. */
    private static final Pattern SPLIT = Pattern.compile("[\\s,;\"'`()\\[\\]{}<>=|!?*]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final int MIN_WITHIN = 12;
    private static final int TOP_SOURCES = 3;

    private MessageSearch() {
    }

    public static Result search(Snapshot snap, String query, int limit) {
        final String raw = query == null ? "" : query.strip();
        if (raw.isEmpty()) {
            return new Result("", List.of(), snap.messageCount(), 0, List.of());
        }
        final String text = raw.length() > MAX_QUERY ? raw.substring(0, MAX_QUERY) : raw;
        final String q = normalize(text);
        final String qPattern = normalize(MessageMasker.mask(text));
        final List<String> words = words(q);

        // A text that names a sending device (IP address or node label) also finds that device's messages.
        final Set<Integer> senders = new HashSet<>();
        if (words.size() == 1) {
            for (int s = 0; s < snap.sourceCount(); s++) {
                final Snapshot.Source src = snap.source(s);
                final String label = snap.nodeLabel(src.nodeId());
                if (q.equalsIgnoreCase(nullToEmpty(src.ipAddr())) || (label != null && q.equalsIgnoreCase(label))) {
                    senders.add(s);
                }
            }
        }

        final int n = snap.messageCount();
        final int[] patternOf = snap.patternOfMessage();
        final List<String> patterns = snap.patterns();
        final String[] patternNorm = new String[patterns.size()];
        final Match[] match = new Match[n];
        final double[] score = new double[n];

        for (int m = 0; m < n; m++) {
            final String msg = normalize(snap.message(m));
            if (msg.isEmpty()) {
                continue;
            }
            if (msg.equals(q)) {
                set(match, score, m, Match.EXACT, 1000);
            } else if (msg.contains(q)) {
                set(match, score, m, Match.CONTAINS, 800 + 100.0 * q.length() / msg.length());
            } else if (msg.length() >= MIN_WITHIN && q.contains(msg)) {
                set(match, score, m, Match.WITHIN, 700 + 100.0 * msg.length() / q.length());
            } else {
                final int p = patternOf[m];
                if (patternNorm[p] == null) {
                    patternNorm[p] = normalize(patterns.get(p));
                }
                final String pat = patternNorm[p];
                if (pat.equals(qPattern) || (pat.length() >= MIN_WITHIN && qPattern.contains(pat))) {
                    set(match, score, m, Match.PATTERN, 600 + 100.0 * Math.min(pat.length(), qPattern.length()) / Math.max(pat.length(), qPattern.length()));
                } else if (!words.isEmpty()) {
                    int found = 0;
                    int foundChars = 0;
                    for (String w : words) {
                        if (msg.contains(w)) {
                            found++;
                            foundChars += w.length();
                        }
                    }
                    final double share = (double) found / words.size();
                    if (found == words.size()) {
                        set(match, score, m, Match.ALL_WORDS, 400 + 100.0 * foundChars / msg.length());
                    } else if (words.size() >= 2 && share >= 0.5) {
                        set(match, score, m, Match.SOME_WORDS, 200 + 100.0 * share);
                    }
                }
            }
        }

        // Aggregate the rows of the messages that matched (plus the senders' messages).
        final long[] count = new long[n];
        final long[] first = new long[n];
        final long[] last = new long[n];
        final long[] example = new long[n];
        final Map<Integer, Map<Integer, Long>> bySource = new HashMap<>();
        final Map<Integer, Map<Integer, Long>> byUei = new HashMap<>();
        Arrays.fill(first, Long.MAX_VALUE);
        for (int r = 0; r < snap.size(); r++) {
            final int m = snap.rowMessage(r);
            if (match[m] == null) {
                if (senders.isEmpty() || !senders.contains(snap.rowSource(r))) {
                    continue;
                }
                set(match, score, m, Match.SENDER, 100);
            }
            final long c = snap.rowCount(r);
            count[m] += c;
            first[m] = Math.min(first[m], snap.rowFirst(r));
            if (snap.rowLast(r) >= last[m]) {
                last[m] = snap.rowLast(r);
                example[m] = snap.rowExample(r);
            }
            bySource.computeIfAbsent(m, k -> new HashMap<>()).merge(snap.rowSource(r), c, Long::sum);
            byUei.computeIfAbsent(m, k -> new HashMap<>()).merge(snap.rowUei(r), c, Long::sum);
        }

        final List<Integer> hitIds = new ArrayList<>();
        for (int m = 0; m < n; m++) {
            if (match[m] != null && count[m] > 0) {
                hitIds.add(m);
            }
        }
        hitIds.sort(Comparator.<Integer>comparingDouble(m -> -score[m]).thenComparingLong(m -> -count[m]));

        final List<Hit> hits = new ArrayList<>();
        for (int m : hitIds.subList(0, Math.min(Math.max(limit, 1), hitIds.size()))) {
            final Map<Integer, Long> src = bySource.get(m);
            final List<Report.Source> top = src.entrySet().stream()
                    .sorted(Map.Entry.<Integer, Long>comparingByValue().reversed())
                    .limit(TOP_SOURCES)
                    .map(e -> {
                        final Snapshot.Source s = snap.source(e.getKey());
                        return new Report.Source(s.key(), s.nodeId(), snap.nodeLabel(s.nodeId()), s.ipAddr(), e.getValue());
                    })
                    .collect(Collectors.toList());
            final Map<String, Long> severities = new HashMap<>();
            final Map<String, Long> other = new HashMap<>();
            byUei.get(m).forEach((ueiId, c) -> {
                final String uei = snap.uei(ueiId);
                final String severity = SyslogUeis.severityOf(uei);
                if (severity == null) {
                    other.merge(uei, c, Long::sum);
                } else {
                    severities.merge(severity, c, Long::sum);
                }
            });
            hits.add(new Hit(match[m], Math.round(score[m] * 10) / 10.0, snap.message(m), patterns.get(patternOf[m]),
                    example[m], count[m], first[m], last[m], src.size(), top,
                    sorted(severities, Comparator.comparingInt(e -> SyslogUeis.severityRank(e.getKey()))),
                    sorted(other, Map.Entry.<String, Long>comparingByValue().reversed())));
        }
        return new Result(text, words, n, hitIds.size(), hits);
    }

    private static void set(Match[] match, double[] score, int m, Match type, double value) {
        if (match[m] == null || value > score[m]) {
            match[m] = type;
            score[m] = value;
        }
    }

    static String normalize(String s) {
        return s == null ? "" : SPACES.matcher(s.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /** The distinct words of a normalized text: two characters or more, trailing punctuation removed. */
    static List<String> words(String normalized) {
        final Set<String> out = new LinkedHashSet<>();
        for (String w : SPLIT.split(normalized)) {
            final String t = w.replaceAll("^[.:/\\-_]+|[.:/\\-_]+$", "");
            if (t.length() >= 2) {
                out.add(t);
            }
        }
        if (out.isEmpty() && !normalized.isBlank()) {
            out.add(normalized.strip());
        }
        return new ArrayList<>(out);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static Map<String, Long> sorted(Map<String, Long> m, Comparator<Map.Entry<String, Long>> order) {
        return m.entrySet().stream().sorted(order)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }
}
