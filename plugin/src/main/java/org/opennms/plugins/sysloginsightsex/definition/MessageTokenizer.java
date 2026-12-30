package org.opennms.plugins.sysloginsightsex.definition;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.opennms.plugins.sysloginsightsex.model.MessageMasker;

/**
 * Splits an example syslog message into the pieces the definition builder shows: the variable parts
 * pattern grouping found (IP addresses, interfaces, numbers...), the plain words between them, and the
 * spaces and punctuation that stay literal. Every variable part and word comes with a regular expression
 * that matches that kind of value and nothing much wider, so the rule built from it stays cheap to run:
 * specific character classes, no {@code .*?}, nothing that can backtrack far.
 */
public final class MessageTokenizer {

    /**
     * @param type    var (a variable part found by pattern grouping), word (plain text the user may turn
     *                into a variable) or text (spaces and punctuation; always literal)
     * @param kind    IP, IF, MAC, NUM, TIME, HEX, UUID or WORD; null for text
     * @param regex   what matches this kind of value; null for text
     * @param name    suggested event parameter name; null for text
     * @param capture whether the builder starts with this part captured into a parameter
     */
    public record Segment(String type, String kind, String text, String regex, String name, boolean capture) {
        Segment withName(String n) {
            return new Segment(type, kind, text, regex, n, capture);
        }
    }

    /** Parameters Syslogd adds to every event itself; a captured value must not reuse these names. */
    static final Set<String> RESERVED = Set.of("syslogmessage", "severity", "timestamp", "process", "processid",
            "service", "hostname", "messageid", "rawsyslogmessage",
            "all", "names-all", "values-all", "day", "month", "year", "hour", "minute", "second", "millisecond", "timezone");

    /**
     * True for names Syslogd sets itself, including group1, group2, … (one per capture group), and for names
     * OpenNMS reads as special %parm[...]% tokens (all, names-all, values-all list every parameter).
     */
    static boolean isReserved(String name) {
        final String n = name.toLowerCase(java.util.Locale.ROOT);
        return RESERVED.contains(n) || n.matches("group\\d+");
    }

    /** A word: starts and ends with a letter, digit, _, % or @; may contain . - / inside (core-sw-12, %LINK-3-UPDOWN). */
    private static final Pattern WORD = Pattern.compile("[\\w%@](?:[\\w%@.\\-/]*[\\w%@])?");
    private static final Pattern IPV4_WITH_SUFFIX = Pattern.compile("(\\d{1,3}(?:\\.\\d{1,3}){3})([/:(])(\\d+)(\\)?)");
    private static final Pattern MONTH = Pattern.compile("(?i)Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec");
    /** Words before a value that make a better parameter name than the generic one (port 22, vlan 100). */
    private static final Set<String> STOPWORDS = Set.of("a", "an", "the", "to", "on", "in", "at", "is", "of", "by",
            "for", "from", "with", "and", "or", "as", "via", "was", "has", "be", "been", "are", "after", "before", "into");
    private static final Set<String> IP_ROLES = Set.of("neighbor", "neighbour", "peer", "host", "server", "client",
            "source", "src", "destination", "dst", "gateway", "gw", "nexthop", "router", "address", "addr", "ip");

    private MessageTokenizer() {
    }

    public static List<Segment> tokenize(String message) {
        final List<Segment> out = new ArrayList<>();
        if (message == null || message.isEmpty()) {
            return out;
        }
        int pos = 0;
        for (MessageMasker.Found f : MessageMasker.find(message)) {
            if (f.start() > pos) {
                literal(message.substring(pos, f.start()), out);
            }
            variable(f.token(), message.substring(f.start(), f.end()), out);
            pos = f.end();
        }
        if (pos < message.length()) {
            literal(message.substring(pos), out);
        }
        return nameParameters(out);
    }

    private static void literal(String text, List<Segment> out) {
        final Matcher m = WORD.matcher(text);
        int pos = 0;
        while (m.find()) {
            if (m.start() > pos) {
                out.add(text(text.substring(pos, m.start())));
            }
            out.add(new Segment("word", "WORD", m.group(), wordRegex(m.group()), "value", false));
            pos = m.end();
        }
        if (pos < text.length()) {
            out.add(text(text.substring(pos)));
        }
    }

    private static Segment text(String s) {
        return new Segment("text", null, s, null, null, false);
    }

    private static void variable(String kind, String text, List<Segment> out) {
        if ("IP".equals(kind)) {
            // 10.1.2.3:514, 10.1.2.3/24, 10.1.2.3(514): the address and the port or prefix are separate values.
            final Matcher m = IPV4_WITH_SUFFIX.matcher(text);
            if (m.matches()) {
                out.add(var("IP", m.group(1)));
                out.add(text(m.group(2)));
                out.add(new Segment("var", "NUM", m.group(3), "\\d+", "/".equals(m.group(2)) ? "prefixLength" : "port", true));
                if (!m.group(4).isEmpty()) {
                    out.add(text(m.group(4)));
                }
                return;
            }
        }
        out.add(var(kind, text));
    }

    private static Segment var(String kind, String text) {
        return new Segment("var", kind, text, kindRegex(kind, text), defaultName(kind), !"TIME".equals(kind));
    }

    static String defaultName(String kind) {
        return switch (kind) {
            case "IP" -> "ipAddress";
            case "IF" -> "ifName";
            case "MAC" -> "macAddress";
            case "NUM" -> "number";
            case "TIME" -> "msgTime";
            case "HEX" -> "hexValue";
            case "UUID" -> "uuid";
            default -> "value";
        };
    }

    /** A regex for this kind of value, shaped by the example where formats vary. */
    static String kindRegex(String kind, String text) {
        return switch (kind) {
            case "IP" -> text.indexOf(':') >= 0
                    ? "[0-9A-Fa-f:]+" + (text.indexOf('/') >= 0 ? "/\\d{1,3}" : "")
                    : "\\d{1,3}(?:\\.\\d{1,3}){3}";
            case "MAC" -> text.indexOf('.') >= 0
                    ? "[0-9A-Fa-f]{4}(?:\\.[0-9A-Fa-f]{4}){2}"
                    : "[0-9A-Fa-f]{2}(?:" + (text.indexOf('-') >= 0 ? "-" : ":") + "[0-9A-Fa-f]{2}){5}";
            case "UUID" -> "[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}";
            case "HEX" -> text.toLowerCase(Locale.ROOT).startsWith("0x") ? "0x[0-9A-Fa-f]+" : "[0-9A-Fa-f]+";
            case "NUM" -> (text.startsWith("-") || text.startsWith("+") ? "[-+]?" : "")
                    + (text.indexOf('.') >= 0 ? "\\d+\\.\\d+" : "\\d+");
            case "IF" -> text.indexOf(' ') >= 0
                    ? "[A-Za-z][\\w-]* \\d[\\w./:-]*"
                    : Character.isDigit(text.charAt(text.length() - 1)) ? "[A-Za-z][\\w./:-]*\\d" : "[A-Za-z][\\w./:-]*";
            case "TIME" -> timeRegex(text);
            default -> wordRegex(text);
        };
    }

    /** Follows the shape of the example: Dec 29 10:15:30 becomes [A-Z][a-z]{2} +\d{1,2} \d{1,2}:\d{2}:\d{2}. */
    static String timeRegex(String text) {
        final StringBuilder sb = new StringBuilder();
        int i = 0;
        boolean afterDecimalPoint = false;
        while (i < text.length()) {
            final char c = text.charAt(i);
            int j = i + 1;
            if (Character.isDigit(c)) {
                while (j < text.length() && Character.isDigit(text.charAt(j))) j++;
                final int n = j - i;
                sb.append(afterDecimalPoint ? "\\d+" : n <= 2 ? "\\d{1,2}" : "\\d{" + n + "}");
            } else if (Character.isLetter(c)) {
                while (j < text.length() && Character.isLetter(text.charAt(j))) j++;
                final String word = text.substring(i, j);
                if (MONTH.matcher(word).matches()) {
                    sb.append("[A-Z][a-z]{2}");
                } else if (word.length() == 1) {
                    sb.append(word); // the T between date and time, or Z for UTC
                } else {
                    sb.append("[A-Z]{2,5}"); // time zone
                }
            } else if (c == ' ') {
                while (j < text.length() && text.charAt(j) == ' ') j++;
                sb.append(" +");
            } else {
                sb.append(escape(String.valueOf(c)));
            }
            afterDecimalPoint = c == '.' || c == ',';
            i = j;
        }
        return sb.toString();
    }

    /** The narrowest character class that still covers words like this one. */
    static String wordRegex(String word) {
        boolean letters = false;
        boolean digits = false;
        boolean underscore = false;
        final StringBuilder other = new StringBuilder();
        boolean dash = false;
        for (char c : word.toCharArray()) {
            if (Character.isLetter(c)) letters = true;
            else if (Character.isDigit(c)) digits = true;
            else if (c == '_') underscore = true;
            else if (c == '-') dash = true;
            else if (other.indexOf(String.valueOf(c)) < 0) other.append(c);
        }
        if (!letters && !underscore && !dash && other.length() == 0) {
            return "\\d+";
        }
        if (letters && underscore && digits && !dash && other.length() == 0) {
            return "\\w+";
        }
        final StringBuilder cls = new StringBuilder("[");
        if (letters) cls.append("A-Za-z");
        if (digits) cls.append("0-9");
        if (underscore) cls.append('_');
        for (char c : other.toString().toCharArray()) {
            cls.append(c == '\\' || c == ']' || c == '[' || c == '^' ? "\\" + c : String.valueOf(c));
        }
        if (dash) cls.append('-');
        return cls.append("]+").toString();
    }

    /** Escapes regex metacharacters so text matches literally. */
    public static String escape(String s) {
        final StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** Better names from the word before a value (port 22 → port), then unique names (ifName, ifName2). */
    private static List<Segment> nameParameters(List<Segment> in) {
        final List<Segment> out = new ArrayList<>(in.size());
        final Set<String> used = new HashSet<>(RESERVED);
        String previousWord = null;
        for (Segment s : in) {
            Segment seg = s;
            if (s.name() != null) {
                String base = s.name();
                final String hint = previousWord == null ? null : camel(previousWord);
                if (hint != null && !STOPWORDS.contains(hint.toLowerCase(Locale.ROOT))) {
                    if ("NUM".equals(s.kind()) || "WORD".equals(s.kind())
                            || ("IP".equals(s.kind()) && IP_ROLES.contains(hint.toLowerCase(Locale.ROOT)))) {
                        base = hint;
                    }
                }
                String name = base;
                for (int i = 2; used.contains(name.toLowerCase(Locale.ROOT)) || isReserved(name); i++) {
                    name = base + i;
                }
                if ("var".equals(s.type())) {
                    used.add(name.toLowerCase(Locale.ROOT)); // words reserve a name only once the user captures them
                }
                seg = s.withName(name);
            }
            out.add(seg);
            if ("word".equals(s.type())) {
                previousWord = s.text();
            } else if (!"text".equals(s.type()) || !s.text().isBlank() && !s.text().trim().matches("[:=#,]+")) {
                previousWord = null;
            }
        }
        return out;
    }

    /** "Duration" → "duration", "src-port" → "srcPort"; null unless it reads as a name. */
    static String camel(String word) {
        if (!word.matches("[A-Za-z][A-Za-z_-]{1,24}")) {
            return null;
        }
        final String[] parts = word.split("[-_]+");
        final StringBuilder sb = new StringBuilder(parts[0].toLowerCase(Locale.ROOT));
        for (int i = 1; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                sb.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }
}
