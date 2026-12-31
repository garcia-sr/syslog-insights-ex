package org.opennms.plugins.sysloginsightsex.definition;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;


/**
 * Writes Syslogd rules ({@code <ueiMatch>}) into a rule file under {@code etc/syslog/}, makes sure
 * {@code syslogd-configuration.xml} imports it, and asks Syslogd to reload.
 *
 * <p>Safety rules:</p>
 * <ul>
 *   <li>Only files this plugin created are changed (they carry {@link #MARKER}); the rule files that ship
 *       with OpenNMS, or that someone wrote by hand, are never touched.</li>
 *   <li>Rules are only ever appended; nothing existing is replaced or removed. When Syslogd already has a rule
 *       for the same UEI (in any file it loads), the install is refused unless the user confirmed it, and an
 *       identical rule (same expression, process and parameters) is always refused.</li>
 *   <li>Both files are copied to {@code etc/syslog-insights-ex-backups/<time>/} before they change, the
 *       result must parse as XML, and each file is replaced in one step (write to a temp file, then move).</li>
 * </ul>
 */
public class SyslogRuleInstaller {

    public static final String MARKER = "Managed by Syslog Insights Ex";
    public static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
    public static final Pattern PARAM_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,63}");
    public static final Pattern UEI = Pattern.compile("uei\\.opennms\\.org/[A-Za-z0-9_./-]{1,200}");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    /** A rule as the builder page sends it. */
    public record Rule(String fileName, String uei, String regex, String process, List<String> params) {
    }

    public record Outcome(String file, boolean fileCreated, boolean importAdded, String backupDir) {
    }

    /**
     * A rule Syslogd already has for a UEI.
     *
     * @param file      where it is, relative to etc (syslogd-configuration.xml or syslog/....syslog.xml)
     * @param order     its position among all rules Syslogd loads (1 = checked first)
     * @param managed   whether the file is one this plugin manages
     * @param identical same expression, process and parameters as the rule being installed
     * @param before    checked before the rule being installed would be (so it wins for messages both match)
     * @param hostConditions the rule only applies to certain senders ({@code hostname-match} / {@code hostaddr-match})
     */
    public record ExistingRule(String file, int order, String matchType, String expression, String process,
                               List<String> params, boolean managed, boolean identical, boolean before,
                               boolean hostConditions) {
    }

    /** Refused because Syslogd already has a rule for this UEI and the user has not confirmed adding another. */
    public static class ExistingRulesException extends IllegalStateException {
        private final List<ExistingRule> rules;

        public ExistingRulesException(String message, List<ExistingRule> rules) {
            super(message);
            this.rules = List.copyOf(rules);
        }

        public List<ExistingRule> rules() {
            return rules;
        }
    }

    public record RuleFile(String name, boolean managed, List<String> ueis) {
    }

    /** Refused because the change would touch a file the plugin does not own. */
    public static class NotManagedException extends IllegalStateException {
        public NotManagedException(String message) {
            super(message);
        }
    }

    private final Path etc;

    public SyslogRuleInstaller(String opennmsHome) {
        this(Path.of(opennmsHome != null && !opennmsHome.isBlank() ? opennmsHome : System.getProperty("opennms.home", "/opt/opennms"), "etc"));
    }

    SyslogRuleInstaller(Path etc) {
        this.etc = etc;
    }

    public Path etc() {
        return etc;
    }

    /** The rule files under etc/syslog, with whether this plugin manages them and the UEIs they set. */
    public List<RuleFile> list() throws IOException {
        final List<RuleFile> files = new ArrayList<>();
        final Path dir = etc.resolve("syslog");
        if (!Files.isDirectory(dir)) {
            return files;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.syslog.xml")) {
            for (Path p : ds) {
                final String content = Files.readString(p, StandardCharsets.UTF_8);
                final List<String> ueis = new ArrayList<>();
                final Matcher m = Pattern.compile("<uei>\\s*([^<]+?)\\s*</uei>").matcher(content);
                while (m.find()) {
                    ueis.add(unescape(m.group(1)));
                }
                final String file = p.getFileName().toString();
                files.add(new RuleFile(file.substring(0, file.length() - ".syslog.xml".length()), content.contains(MARKER), ueis));
            }
        }
        files.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return files;
    }

    public synchronized Outcome install(Rule rule) throws Exception {
        return install(rule, false);
    }

    /**
     * Appends the rule. With existing rules for the same UEI, {@code confirmed} must be true; an identical rule is
     * refused either way.
     */
    public synchronized Outcome install(Rule rule, boolean confirmed) throws Exception {
        validate(rule);
        final List<ExistingRule> existing = findRules(rule);
        final List<ExistingRule> same = existing.stream().filter(ExistingRule::identical).toList();
        if (!same.isEmpty()) {
            throw new ExistingRulesException("An identical rule for " + rule.uei() + " is already installed in "
                    + same.get(0).file() + ". No changes were made.", existing);
        }
        if (!existing.isEmpty() && !confirmed) {
            throw new ExistingRulesException("Syslogd already has " + existing.size() + " rule(s) for " + rule.uei()
                    + ". Confirm to add another rule.", existing);
        }
        final Path syslogDir = etc.resolve("syslog");
        final Path ruleFile = syslogDir.resolve(rule.fileName() + ".syslog.xml");
        final Path mainFile = etc.resolve("syslogd-configuration.xml");
        if (!Files.isRegularFile(mainFile)) {
            throw new IllegalStateException("Cannot find " + mainFile + ". Syslogd may not be configured on this server.");
        }

        final boolean exists = Files.exists(ruleFile);
        final String block = ueiMatch(rule);
        String content;
        if (exists) {
            content = Files.readString(ruleFile, StandardCharsets.UTF_8);
            if (!content.contains(MARKER)) {
                throw new NotManagedException("syslog/" + ruleFile.getFileName() + " is not managed by Syslog Insights Ex and cannot be modified. Choose a different file name.");
            }
            // Append only: existing rules in the file stay as they are.
            final int end = content.lastIndexOf("</ueiList>");
            if (end < 0) {
                throw new IllegalStateException("syslog/" + ruleFile.getFileName() + " has no <ueiList> element. Correct or remove the file first.");
            }
            content = content.substring(0, end) + block + "    " + content.substring(end);
        } else {
            content = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<!-- " + MARKER + ". Rules are added (never replaced) from its definition builder;\n"
                    + "     hand edits are kept, but keep this comment or the plugin will stop updating the file. -->\n"
                    + "<syslogd-configuration-group>\n"
                    + "    <ueiList>\n"
                    + block
                    + "    </ueiList>\n"
                    + "</syslogd-configuration-group>\n";
        }
        checkWellFormed(content, "syslog/" + ruleFile.getFileName());

        final String importPath = "syslog/" + rule.fileName() + ".syslog.xml";
        String main = Files.readString(mainFile, StandardCharsets.UTF_8);
        final boolean importAdded = !Pattern.compile("<import-file>\\s*" + Pattern.quote(importPath) + "\\s*</import-file>").matcher(main).find();
        if (importAdded) {
            final int end = main.lastIndexOf("</syslogd-configuration>");
            if (end < 0) {
                throw new IllegalStateException("syslogd-configuration.xml has no closing </syslogd-configuration> tag.");
            }
            main = main.substring(0, end) + "    <import-file>" + importPath + "</import-file>\n" + main.substring(end);
            checkWellFormed(main, "syslogd-configuration.xml");
        }

        // Back up, then write the rule file before the import so Syslogd never imports a missing file.
        final Path backup = etc.resolve("syslog-insights-ex-backups").resolve(STAMP.format(Instant.now()));
        Files.createDirectories(backup);
        if (exists) {
            Files.copy(ruleFile, backup.resolve(ruleFile.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        if (importAdded) {
            Files.copy(mainFile, backup.resolve(mainFile.getFileName()), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.createDirectories(syslogDir);
        writeAtomically(ruleFile, content);
        if (importAdded) {
            writeAtomically(mainFile, main);
        }
        SyslogTestSender.AUDIT.info("added Syslogd rule for {} in {} ({} existing rule(s) for this UEI; backup in {})",
                rule.uei(), ruleFile, existing.size(), backup);
        return new Outcome(importPath, !exists, importAdded, etc.relativize(backup).toString());
    }

    /**
     * The rules Syslogd loads for the rule's UEI, in the order Syslogd checks them: the {@code <ueiMatch>} elements
     * of syslogd-configuration.xml, then those of each {@code <import-file>} in order. {@code before} assumes the
     * new rule is appended to {@code syslog/<fileName>.syslog.xml}.
     */
    public List<ExistingRule> findRules(Rule rule) throws Exception {
        final List<ExistingRule> out = new ArrayList<>();
        final Path mainFile = etc.resolve("syslogd-configuration.xml");
        if (!Files.isRegularFile(mainFile)) {
            return out;
        }
        final List<String> files = new ArrayList<>();
        files.add("syslogd-configuration.xml");
        final org.w3c.dom.Document main = parse(mainFile);
        final org.w3c.dom.NodeList imports = main.getElementsByTagName("import-file");
        for (int i = 0; i < imports.getLength(); i++) {
            files.add(imports.item(i).getTextContent().trim());
        }
        final String target = rule.fileName() == null ? null : "syslog/" + rule.fileName() + ".syslog.xml";
        final int targetIndex = target == null || !files.contains(target) ? Integer.MAX_VALUE : files.indexOf(target);
        int order = 0;
        for (int f = 0; f < files.size(); f++) {
            final Path path = etc.resolve(files.get(f)).normalize();
            if (!path.startsWith(etc) || !Files.isRegularFile(path)) {
                continue;
            }
            final org.w3c.dom.Document doc = f == 0 ? main : parse(path);
            final boolean managed = Files.readString(path, StandardCharsets.UTF_8).contains(MARKER);
            final org.w3c.dom.NodeList rules = doc.getElementsByTagName("ueiMatch");
            for (int r = 0; r < rules.getLength(); r++) {
                order++;
                final org.w3c.dom.Element e = (org.w3c.dom.Element) rules.item(r);
                if (!rule.uei().equals(text(e, "uei"))) {
                    continue;
                }
                final org.w3c.dom.Element match = first(e, "match");
                final org.w3c.dom.Element process = first(e, "process-match");
                final String type = match == null ? "" : match.getAttribute("type");
                final String expression = match == null ? "" : match.getAttribute("expression");
                final String proc = process == null ? null : process.getAttribute("expression");
                final List<String> params = new ArrayList<>();
                final org.w3c.dom.NodeList pa = e.getElementsByTagName("parameter-assignment");
                for (int i = 0; i < pa.getLength(); i++) {
                    final org.w3c.dom.Element p = (org.w3c.dom.Element) pa.item(i);
                    params.add(p.getAttribute("matching-group") + "=" + p.getAttribute("parameter-name"));
                }
                final List<String> wanted = new ArrayList<>();
                final List<String> names = rule.params() == null ? List.of() : rule.params();
                for (int i = 0; i < names.size(); i++) {
                    wanted.add((i + 1) + "=" + names.get(i));
                }
                final boolean identical = "regex".equals(type) && expression.equals(rule.regex())
                        && Objects.equals(blankToNull(proc), blankToNull(rule.process())) && params.equals(wanted);
                final boolean hostConditions = first(e, "hostname-match") != null || first(e, "hostaddr-match") != null;
                out.add(new ExistingRule(files.get(f), order, type, expression, blankToNull(proc), params, managed,
                        identical, f <= targetIndex, hostConditions));
            }
        }
        return out;
    }

    private static org.w3c.dom.Document parse(Path file) throws Exception {
        final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        } catch (Exception ignored) {
            // not supported by this parser
        }
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(file.toFile());
    }

    private static org.w3c.dom.Element first(org.w3c.dom.Element parent, String name) {
        final org.w3c.dom.NodeList l = parent.getElementsByTagName(name);
        return l.getLength() == 0 ? null : (org.w3c.dom.Element) l.item(0);
    }

    private static String text(org.w3c.dom.Element parent, String name) {
        final org.w3c.dom.Element e = first(parent, name);
        return e == null ? null : e.getTextContent().trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    static void validate(Rule r) {
        if (r.fileName() == null || !FILE_NAME.matcher(r.fileName()).matches()) {
            throw new IllegalArgumentException("File name must contain only letters, digits, - and _ (maximum 64 characters, without .syslog.xml).");
        }
        if (r.uei() == null || !UEI.matcher(r.uei()).matches()) {
            throw new IllegalArgumentException("UEI must start with uei.opennms.org/ and contain only letters, digits and . _ / -.");
        }
        final Pattern p = RegexTester.compile(r.regex());
        final int groups = p.matcher("").groupCount();
        final List<String> params = r.params() == null ? List.of() : r.params();
        if (params.size() != groups) {
            throw new IllegalArgumentException("The expression has " + groups + " capture group(s) but " + params.size() + " parameter name(s) were given.");
        }
        final Set<String> seen = new HashSet<>();
        for (String name : params) {
            if (name == null || !PARAM_NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("Parameter name '" + name + "' is not valid. Names must start with a letter and contain only letters, digits, _ and - (no dots or spaces).");
            }
            if (MessageTokenizer.isReserved(name)) {
                throw new IllegalArgumentException("'" + name + "' is reserved by Syslogd or OpenNMS. Choose a different name.");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Parameter name '" + name + "' is used more than once.");
            }
        }
        if (r.process() != null && !r.process().isBlank()) {
            RegexTester.compile(r.process());
        }
    }

    /** The {@code <ueiMatch>} element, indented for the file. Element order follows the syslogd schema. */
    public static String ueiMatch(Rule r) {
        final StringBuilder sb = new StringBuilder("        <ueiMatch>\n");
        if (r.process() != null && !r.process().isBlank()) {
            sb.append("            <process-match expression=\"").append(escape(r.process())).append("\"/>\n");
        }
        sb.append("            <match type=\"regex\" expression=\"").append(escape(r.regex())).append("\"/>\n");
        sb.append("            <uei>").append(escape(r.uei())).append("</uei>\n");
        final List<String> params = r.params() == null ? List.of() : r.params();
        for (int i = 0; i < params.size(); i++) {
            sb.append("            <parameter-assignment matching-group=\"").append(i + 1)
                    .append("\" parameter-name=\"").append(escape(params.get(i))).append("\"/>\n");
        }
        return sb.append("        </ueiMatch>\n").toString();
    }

    private static void checkWellFormed(String xml, String what) {
        try {
            final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(what + " would not be valid XML after the change (" + e.getMessage() + "). No changes were written.");
        }
    }

    private static void writeAtomically(Path target, String content) throws IOException {
        final Path tmp = target.resolveSibling("." + target.getFileName() + ".sx-tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }
}
