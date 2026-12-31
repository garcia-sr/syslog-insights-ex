package org.opennms.plugins.sysloginsightsex.definition;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Sends one test syslog message to this server's own Syslogd, to show that a new rule and event definition work.
 *
 * <p>Deliberately narrow, so it cannot be used to send arbitrary data:</p>
 * <ul>
 *   <li>The message is never taken from the request. It is a copy of a message Syslogd already received and stored
 *       (the report row's example event), with its original facility, severity and process.</li>
 *   <li>It is only sent if a Syslogd rule for the UEI is installed and matches it, checked the way Syslogd checks.</li>
 *   <li>Printable ASCII only, limited in length; the header host name is a random tag used to find the result.</li>
 *   <li>One UDP datagram, from and to this machine (loopback, or the address Syslogd is configured to listen on if
 *       that is one of this machine's own addresses), on Syslogd's configured port.</li>
 *   <li>One test at a time on the whole server, and at most one every {@link #MIN_INTERVAL_MS} ms.</li>
 * </ul>
 * <p>The result is looked up with a few primary-key queries for at most {@link #WAIT_MS} ms.</p>
 */
public class SyslogTestSender {
    /** Admin actions, under a logger name outside org.opennms so OpenNMS' default logging (org.opennms at WARN) keeps it. */
    public static final Logger AUDIT = LoggerFactory.getLogger("syslog-insights-ex.audit");

    public static final long MIN_INTERVAL_MS = 10_000;
    public static final long WAIT_MS = 10_000;
    static final long ALARM_WAIT_MS = 3_000;
    static final long POLL_MS = 500;
    static final int MAX_MESSAGE = 1500;
    static final String TAG_PREFIX = "sx-test-";
    static final Pattern PROCESS = Pattern.compile("[A-Za-z0-9%._/-]{1,64}");
    private static final Pattern PRINTABLE_ASCII = Pattern.compile("[\\x20-\\x7E]+");
    private static final DateTimeFormatter RFC3164 = DateTimeFormatter.ofPattern("MMM ppd HH:mm:ss", Locale.ENGLISH);
    /** Syslogd's facility codes (SyslogFacility), plus the spellings Syslogd.events.xml uses. */
    private static final List<String> FACILITIES = List.of("kernel", "user", "mail", "system", "auth", "syslog", "lpd",
            "news", "uucp", "clock", "authpriv", "ftp", "ntp", "audit", "alert", "cron",
            "local0", "local1", "local2", "local3", "local4", "local5", "local6", "local7");
    private static final List<String> SEVERITIES = List.of("Emergency", "Alert", "Critical", "Error", "Warning", "Notice",
            "Informational", "Debug");

    /** The database lookups the sender needs (implemented by SyslogEventRepository). */
    public interface Events {
        Optional<StoredSyslog> storedSyslog(long eventId) throws SQLException;

        long maxEventId() throws SQLException;

        Optional<TestEvent> testEvent(String hostTag, long afterEventId) throws SQLException;
    }

    public record StoredSyslog(long eventId, String uei, String message, String process, String facility, String severity) {
    }

    public record TestEvent(long eventId, String uei, String logMessage, int severity, Integer nodeId, String nodeLabel,
                            Integer alarmId, String message, String process) {
    }

    /** Sends one datagram. */
    public interface Transport {
        void send(byte[] data, InetSocketAddress target) throws IOException;
    }

    /** Refused: nothing was sent. {@code code} is a stable name for the page. */
    public static class Refused extends IllegalStateException {
        private final String code;
        private final int status;

        Refused(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public String code() {
            return code;
        }

        public int status() {
            return status;
        }
    }

    /** What would be sent, and the installed rule it matches. The line's host name is {@code tag}. */
    public record Preview(String line, String tag, long eventId, String message, String process, String facility,
                          String severity, SyslogRuleInstaller.ExistingRule rule) {
    }

    /**
     * @param status received (with the expected UEI), other-uei (another rule matched first), or not-received
     * @param exact  the received message and process are the same as the original's
     */
    public record Result(Preview sent, String status, TestEvent event, boolean exact) {
    }

    private final Events events;
    private final SyslogRuleInstaller installer;
    private final Transport transport;
    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final ReentrantLock lock = new ReentrantLock();
    private final SecureRandom random = new SecureRandom();
    private long lastSent = Long.MIN_VALUE / 2;

    interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    public SyslogTestSender(Events events, SyslogRuleInstaller installer) {
        this(events, installer, SyslogTestSender::udp, System::currentTimeMillis, Thread::sleep);
    }

    SyslogTestSender(Events events, SyslogRuleInstaller installer, Transport transport, LongSupplier clock, Sleeper sleeper) {
        this.events = events;
        this.installer = installer;
        this.transport = transport;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /** The message a test would send for this UEI and example event. Sends nothing. */
    public Preview preview(String uei, long eventId) throws Exception {
        return prepare(uei, eventId, TAG_PREFIX + "00000000");
    }

    /** Sends the test message and waits (at most {@link #WAIT_MS} ms) for the event Syslogd creates from it. */
    public Result send(String uei, long eventId, String user) throws Exception {
        if (!lock.tryLock()) {
            throw new Refused(429, "busy", "A test message is already being sent. Try again in a few seconds.");
        }
        try {
            final long wait = lastSent + MIN_INTERVAL_MS - clock.getAsLong();
            if (wait > 0) {
                throw new Refused(429, "rate-limited", "A test message was sent less than " + MIN_INTERVAL_MS / 1000
                        + " seconds ago. Try again in " + Math.max(1, (wait + 999) / 1000) + " seconds.");
            }
            final Preview p = prepare(uei, eventId, TAG_PREFIX + HexFormat.of().formatHex(randomBytes(4)));
            final InetSocketAddress target = syslogdAddress();
            final long before = events.maxEventId();
            lastSent = clock.getAsLong();
            transport.send(p.line().getBytes(StandardCharsets.US_ASCII), target);
            AUDIT.info("{} sent a test syslog message for {} (example event {}, tag {}) to {}",
                    user, uei, eventId, p.tag(), target);

            final long deadline = clock.getAsLong() + WAIT_MS;
            Optional<TestEvent> found = Optional.empty();
            while (found.isEmpty() && clock.getAsLong() < deadline) {
                sleeper.sleep(POLL_MS);
                found = events.testEvent(p.tag(), before);
            }
            if (found.isEmpty()) {
                return new Result(p, "not-received", null, false);
            }
            TestEvent ev = found.get();
            // Alarmd links the alarm to the event shortly after the event is stored.
            final long alarmDeadline = clock.getAsLong() + ALARM_WAIT_MS;
            while (ev.alarmId() == null && uei.equals(ev.uei()) && clock.getAsLong() < alarmDeadline) {
                sleeper.sleep(POLL_MS);
                ev = events.testEvent(p.tag(), before).orElse(ev);
            }
            final boolean exact = p.message().equals(ev.message()) && java.util.Objects.equals(p.process(), ev.process());
            return new Result(p, uei.equals(ev.uei()) ? "received" : "other-uei", ev, exact);
        } finally {
            lock.unlock();
        }
    }

    private Preview prepare(String uei, long eventId, String tag) throws Exception {
        if (uei == null || !SyslogRuleInstaller.UEI.matcher(uei).matches()) {
            throw new Refused(400, "invalid", "Invalid UEI.");
        }
        final StoredSyslog stored = events.storedSyslog(eventId)
                .orElseThrow(() -> new Refused(404, "no-example", "The example message (event " + eventId
                        + ") is no longer stored. Open the definition builder again from the report."));
        final String message = stored.message();
        if (message == null || message.isEmpty()) {
            throw new Refused(409, "no-message", "The example event has no syslog message.");
        }
        if (message.length() > MAX_MESSAGE || !PRINTABLE_ASCII.matcher(message).matches()) {
            throw new Refused(409, "unsupported-message", "The example message cannot be sent as a test: it is longer than "
                    + MAX_MESSAGE + " characters or contains characters other than printable ASCII.");
        }
        if (stored.process() != null && !PROCESS.matcher(stored.process()).matches()) {
            throw new Refused(409, "unsupported-message", "The example message cannot be sent as a test: its process name contains unsupported characters.");
        }
        final int facility = facilityCode(stored.facility());
        final int severity = SEVERITIES.indexOf(stored.severity());
        if (facility < 0 || severity < 0) {
            throw new Refused(409, "unsupported-message", "The example message cannot be sent as a test: unknown facility or severity.");
        }

        final List<SyslogRuleInstaller.ExistingRule> rules = installer.findRules(new SyslogRuleInstaller.Rule(null, uei, "", null, List.of()));
        if (rules.isEmpty()) {
            throw new Refused(409, "no-rule", "No Syslogd rule for " + uei + " is installed. Install the rule in step 4 first.");
        }
        SyslogRuleInstaller.ExistingRule match = null;
        boolean hostOnly = false;
        for (SyslogRuleInstaller.ExistingRule r : rules) {
            if (r.hostConditions()) {
                hostOnly = true;
                continue;
            }
            if (matches(r, message, stored.process())) {
                match = r;
                break;
            }
        }
        if (match == null) {
            throw new Refused(409, hostOnly ? "host-conditions" : "no-match", hostOnly
                    ? "The installed rule for " + uei + " only applies to certain senders (hostname-match or hostaddr-match). A test sent from the OpenNMS server cannot match it."
                    : "The example message does not match the installed Syslogd rule for " + uei + ". Check the expression and install the rule again.");
        }
        final String line = line(facility * 8 + severity, ZonedDateTime.now(ZoneId.systemDefault()), tag, stored.process(), message);
        return new Preview(line, tag, eventId, message, stored.process(), stored.facility(), stored.severity(), match);
    }

    /** The rule applies to the message the way Syslogd decides it (regex: find; substr: contains; process: find). */
    static boolean matches(SyslogRuleInstaller.ExistingRule r, String message, String process) {
        if (r.process() != null && (process == null || !find(r.process(), process))) {
            return false;
        }
        return switch (r.matchType()) {
            case "substr" -> message.contains(r.expression());
            case "regex" -> find(r.expression(), message);
            default -> false;
        };
    }

    private static boolean find(String regex, String text) {
        try {
            final Matcher m = Pattern.compile(regex).matcher(new RegexTester.Deadline(text, System.nanoTime() + 200_000_000L));
            return m.find();
        } catch (RuntimeException e) {
            return false; // invalid or too slow: Syslogd would not match it either in a useful way
        }
    }

    /** An RFC 3164 line, the format Syslogd's default parsers read: {@code <PRI>Mmm dd hh:mm:ss host process: message}. */
    static String line(int pri, ZonedDateTime time, String host, String process, String message) {
        return "<" + pri + ">" + RFC3164.format(time) + " " + host + " " + (process == null ? "" : process + ": ") + message;
    }

    static int facilityCode(String name) {
        if (name == null) {
            return -1;
        }
        final String n = name.toLowerCase(Locale.ROOT);
        return switch (n) {
            case "daemon" -> 3;
            case "lpr" -> 6;
            case "security" -> 4;
            default -> FACILITIES.indexOf(n);
        };
    }

    /**
     * Where Syslogd listens: its configured port on the loopback address, or on its configured listen-address when that
     * is one of this machine's own addresses. Anything else is refused, so the message never leaves the machine.
     */
    InetSocketAddress syslogdAddress() throws Exception {
        final Path config = installer.etc().resolve("syslogd-configuration.xml");
        if (!Files.isRegularFile(config)) {
            throw new Refused(409, "no-syslogd", "Cannot find syslogd-configuration.xml. Syslogd may not be configured on this server.");
        }
        final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        } catch (Exception ignored) {
            // not supported by this parser
        }
        final NodeList list = f.newDocumentBuilder().parse(config.toFile()).getElementsByTagName("configuration");
        final Element c = list.getLength() == 0 ? null : (Element) list.item(0);
        int port = 10514;
        String listen = null;
        if (c != null) {
            if (!c.getAttribute("syslog-port").isBlank()) {
                port = Integer.parseInt(c.getAttribute("syslog-port").trim());
            }
            listen = c.getAttribute("listen-address").trim();
        }
        if (port < 1 || port > 65535) {
            throw new Refused(409, "no-syslogd", "Syslogd's configured port is not valid.");
        }
        InetAddress address = InetAddress.getLoopbackAddress();
        if (listen != null && !listen.isEmpty()) {
            final InetAddress configured = InetAddress.getByName(literalOnly(listen));
            if (!configured.isAnyLocalAddress()) {
                if (!configured.isLoopbackAddress() && NetworkInterface.getByInetAddress(configured) == null) {
                    throw new Refused(409, "no-syslogd", "Syslogd listens on " + listen + ", which is not an address of this server.");
                }
                address = configured;
            }
        }
        return new InetSocketAddress(address, port);
    }

    /** Only an IP literal: never a name that would need a DNS lookup. */
    private static String literalOnly(String s) {
        if (!s.matches("[0-9.]+|[0-9A-Fa-f:.]+")) {
            throw new Refused(409, "no-syslogd", "Syslogd's listen-address is not an IP address; the test supports IP addresses only.");
        }
        return s;
    }

    private byte[] randomBytes(int n) {
        final byte[] b = new byte[n];
        random.nextBytes(b);
        return b;
    }

    private static void udp(byte[] data, InetSocketAddress target) throws IOException {
        // Bound to the target's own (local) address, so the datagram never leaves this machine.
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(target.getAddress(), 0))) {
            socket.send(new DatagramPacket(data, data.length, target));
        }
    }
}
