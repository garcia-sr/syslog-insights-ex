package org.opennms.plugins.sysloginsightsex.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a raw syslog message into a pattern by replacing the parts that vary between otherwise
 * identical messages (timestamps, addresses, interface names, numbers) with placeholders such as
 * {@code <IP>} or {@code <IF>}. Messages that produce the same pattern are counted together.
 *
 * <p>Rules run in order; earlier rules protect their text from later ones (a timestamp is masked as
 * {@code <TIME>} before the number rule could split it into three {@code <NUM>}s).</p>
 */
public final class MessageMasker {

    private record Rule(Pattern pattern, String token) {
    }

    /** A variable part found in the original message: [start, end) and its token name without brackets (IP, IF, ...). */
    public record Found(int start, int end, String token) {
    }

    private static final int CI = Pattern.CASE_INSENSITIVE;

    private static final List<Rule> RULES = List.of(
            // 2026-12-29T10:15:30.123Z, 2026-12-29 10:15:30+01:00
            new Rule(Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?"), "<TIME>"),
            // Dec 29 10:15:30, *Mar  1 00:01:02.123, Dec 29 2026 10:15:30 (optionally with a time zone)
            new Rule(Pattern.compile("\\*?\\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\s+\\d{1,2}(?:\\s+\\d{4})?\\s+\\d{1,2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:\\s+(?:UTC|GMT|[ECMP][SD]T|CES?T|BST|IST|JST|AES?T)\\b)?", CI), "<TIME>"),
            new Rule(Pattern.compile("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b", CI), "<UUID>"),
            // aa:bb:cc:dd:ee:ff, aa-bb-cc-dd-ee-ff, aabb.ccdd.eeff
            new Rule(Pattern.compile("\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b|\\b[0-9a-f]{4}\\.[0-9a-f]{4}\\.[0-9a-f]{4}\\b", CI), "<MAC>"),
            // 10.1.2.3, 10.1.2.3/24, 10.1.2.3:514, 10.1.2.3(514)
            new Rule(Pattern.compile("(?<![\\d.])(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}(?:/\\d{1,2}|:\\d{1,5}|\\(\\d{1,5}\\))?(?![\\d.])"), "<IP>"),
            // IPv6: at least two colons, and either a '::' or a hex letter so leftover times never match
            new Rule(Pattern.compile("(?<![\\w:])(?=[0-9a-f:]*(?:::|[a-f]))(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?:/\\d{1,3})?(?![\\w:])", CI), "<IP>"),
            // 10:15:30 (after MAC and IPv6, whose digit groups look like times), 10:15:30.123
            new Rule(Pattern.compile("\\b\\d{1,2}:\\d{2}:\\d{2}(?:[.,]\\d+)?\\b"), "<TIME>"),
            // Cisco / Arista / generic: GigabitEthernet1/0/1, Gi1/0/1.100, Te1/1/1, Po10, Vlan100, Ethernet1/1
            new Rule(Pattern.compile("\\b(?:(?:Ten|TwentyFive|Forty|Hundred)?Gig(?:abit)?E(?:thernet)?|FastEthernet|Ethernet|Port-channel|Vlan|Loopback|Tunnel|Serial|Management|BDI|BVI|Dialer|Virtual-Access|Virtual-Template|Gi|Te|Tw|Fa|Fo|Hu|Eth|Et|Po|Vl|Lo|Tu|Se|Mgmt)\\s?\\d+(?:/\\d+)*(?:[.:]\\d+)?\\b", CI), "<IF>"),
            // Juniper: ge-0/0/0.0, xe-1/2/3, ae12.100, irb.100, fxp0
            new Rule(Pattern.compile("\\b(?:(?:ge|xe|et|fe|so|gr|ip|lt|vt)-\\d+/\\d+/\\d+(?:[:.]\\d+)*|(?:ae|reth|fxp|em)\\d+(?:\\.\\d+)?|(?:irb|vlan|lo0)\\.\\d+)\\b", CI), "<IF>"),
            // Linux: eth0, ens192, eno1, enp0s3, wlan0, bond0, br0
            new Rule(Pattern.compile("\\b(?:eth|ens|eno|enp\\d+s|wlan|bond|br|veth)\\d+[a-z0-9]*(?:\\.\\d+)?\\b"), "<IF>"),
            new Rule(Pattern.compile("\\b0x[0-9a-f]+\\b", CI), "<HEX>"),
            // Long hex runs (session ids, hashes) that contain at least one digit and one letter
            new Rule(Pattern.compile("\\b(?=[0-9a-f]*\\d)(?=[0-9a-f]*[a-f])[0-9a-f]{12,}\\b", CI), "<HEX>"),
            // Standalone numbers. Not when glued to a word or after '-', so Cisco mnemonics such as
            // %LINK-3-UPDOWN and names such as core-sw-12 survive intact.
            new Rule(Pattern.compile("(?<![\\w\\-%<])[-+]?\\d+(?:\\.\\d+)?(?![\\w>])"), "<NUM>"));

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private MessageMasker() {
    }

    public static String mask(String message) {
        if (message == null) {
            return "";
        }
        String out = message;
        for (Rule rule : RULES) {
            final Matcher m = rule.pattern().matcher(out);
            if (m.find()) {
                out = m.replaceAll(Matcher.quoteReplacement(rule.token()));
            }
        }
        return WHITESPACE.matcher(out).replaceAll(" ").trim();
    }

    /**
     * Finds the same variable parts {@link #mask} would replace, as positions in the original message, in
     * order. Rules run in the same order and a part claimed by an earlier rule is never matched again.
     */
    public static List<Found> find(String message) {
        final List<Found> found = new ArrayList<>();
        if (message == null || message.isEmpty()) {
            return found;
        }
        final boolean[] claimed = new boolean[message.length()];
        for (Rule rule : RULES) {
            final Matcher m = rule.pattern().matcher(message);
            while (m.find()) {
                if (m.end() == m.start() || overlaps(claimed, m.start(), m.end())) {
                    continue;
                }
                for (int i = m.start(); i < m.end(); i++) {
                    claimed[i] = true;
                }
                final String token = rule.token();
                found.add(new Found(m.start(), m.end(), token.substring(1, token.length() - 1)));
            }
        }
        found.sort(Comparator.comparingInt(Found::start));
        return found;
    }

    private static boolean overlaps(boolean[] claimed, int start, int end) {
        for (int i = start; i < end; i++) {
            if (claimed[i]) {
                return true;
            }
        }
        return false;
    }
}
