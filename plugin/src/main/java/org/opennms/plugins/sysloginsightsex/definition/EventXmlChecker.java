package org.opennms.plugins.sysloginsightsex.definition;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

/**
 * Checks one {@code <event>} definition before the builder adds it to the Event Configuration.
 *
 * <ol>
 *   <li>Parses it safely: no DOCTYPE, no external entities, size-limited.</li>
 *   <li>Validates it against the {@code eventconf.xsd} of the running OpenNMS ({@code share/xsds}).</li>
 *   <li>Adds what the schema can't say: exactly one uei/event-label/descr/logmsg/severity, a known severity,
 *       the UEI the Syslogd rule uses, alarm-type 1-3.</li>
 *   <li>Refuses elements that run commands or send events elsewhere ({@code autoaction}, {@code operaction},
 *       {@code script}, {@code tticket}, {@code forward}), and active HTML (scripts, event handlers,
 *       {@code javascript:} links) in any text, since descriptions are shown as HTML in the web UI.</li>
 * </ol>
 */
public class EventXmlChecker {

    public static final String NS = "http://xmlns.opennms.org/xsd/eventconf";
    public static final int MAX_LENGTH = 64 * 1024;

    static final Set<String> SEVERITIES = Set.of("Indeterminate", "Cleared", "Normal", "Warning", "Minor", "Major", "Critical");
    static final Set<String> REQUIRED_ONCE = Set.of("uei", "event-label", "descr", "logmsg", "severity");
    /** Elements that make OpenNMS run something or send the event somewhere: not added from a web page. */
    static final Set<String> FORBIDDEN = Set.of("autoaction", "operaction", "script", "tticket", "forward");

    private static final Pattern ACTIVE_HTML = Pattern.compile(
            "<\\s*/?\\s*(script|iframe|frame|frameset|object|embed|applet|style|link|meta|base|form|svg|math|template)\\b"
                    + "|\\son[a-z]+\\s*="
                    + "|(javascript|vbscript|livescript)\\s*:"
                    + "|data\\s*:\\s*text/html"
                    + "|expression\\s*\\(",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(x[0-9a-f]+|[0-9]+);?", Pattern.CASE_INSENSITIVE);

    private final Path xsd;
    private volatile Schema schema;

    public EventXmlChecker(String opennmsHome) {
        this(Path.of(opennmsHome, "share", "xsds", "eventconf.xsd"));
    }

    public EventXmlChecker(Path xsd) {
        this.xsd = xsd;
    }

    /** @return the problems found, in plain words; empty when the definition can be added */
    public List<String> check(String xml, String expectedUei) {
        final List<String> problems = new ArrayList<>();
        if (xml == null || xml.isBlank()) {
            problems.add("The event XML is empty.");
            return problems;
        }
        if (xml.length() > MAX_LENGTH) {
            problems.add("The event XML is too long (more than " + MAX_LENGTH / 1024 + " KB).");
            return problems;
        }

        final Document doc;
        try {
            doc = parse(xml);
        } catch (SAXParseException e) {
            problems.add("Not well-formed XML" + where(e) + ": " + clean(e.getMessage()));
            return problems;
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            problems.add("The XML can't be checked safely on this server (" + clean(e.getMessage()) + ").");
            return problems;
        } catch (Exception e) {
            problems.add("Not well-formed XML: " + clean(e.getMessage()));
            return problems;
        }

        final Element root = doc.getDocumentElement();
        if (!"event".equals(root.getLocalName()) || !NS.equals(root.getNamespaceURI())) {
            problems.add("The XML must be a single <event xmlns=\"" + NS + "\"> element.");
            return problems;
        }

        // 1. the schema of the running OpenNMS
        try {
            final List<String> schemaErrors = new ArrayList<>();
            final Validator v = schema().newValidator();
            // The document is already parsed (no DTD possible); these only harden further where supported.
            optional(() -> v.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, ""));
            optional(() -> v.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, ""));
            v.setErrorHandler(new ErrorHandler() {
                @Override public void warning(SAXParseException e) { }
                @Override public void error(SAXParseException e) { schemaErrors.add("Schema: " + clean(e.getMessage())); }
                @Override public void fatalError(SAXParseException e) { schemaErrors.add("Schema: " + clean(e.getMessage())); }
            });
            v.validate(new DOMSource(root));
            schemaErrors.stream().distinct().limit(10).forEach(problems::add);
        } catch (Exception e) {
            problems.add("Could not check the XML against eventconf.xsd (" + clean(e.getMessage()) + ").");
        }

        // 2. what the schema leaves open
        for (String name : REQUIRED_ONCE) {
            final int n = children(root, name).size();
            if (n != 1) problems.add("<" + name + "> must appear exactly once (found " + n + ").");
        }
        final List<Element> ueis = children(root, "uei");
        if (ueis.size() == 1 && expectedUei != null && !expectedUei.equals(ueis.get(0).getTextContent().trim())) {
            problems.add("The <uei> in the XML (" + ueis.get(0).getTextContent().trim() + ") must be the same as the UEI field ("
                    + expectedUei + "), because the Syslogd rule in step 4 uses that one.");
        }
        final List<Element> sev = children(root, "severity");
        if (sev.size() == 1 && !SEVERITIES.contains(sev.get(0).getTextContent().trim())) {
            problems.add("<severity> must be one of " + String.join(", ", sortedSeverities()) + ".");
        }
        for (Element a : children(root, "alarm-data")) {
            final String type = a.getAttribute("alarm-type").trim();
            if (!type.matches("[123]")) problems.add("alarm-type must be 1 (problem), 2 (resolution) or 3 (problem without resolution).");
            if (a.getAttribute("reduction-key").isBlank()) problems.add("<alarm-data> needs a reduction-key.");
        }

        // 3. nothing that runs or sends anything, and no active HTML anywhere
        walk(root, problems);
        return problems;
    }

    private void walk(Element e, List<String> problems) {
        if (NS.equals(e.getNamespaceURI()) && FORBIDDEN.contains(e.getLocalName())) {
            problems.add("<" + e.getLocalName() + "> is not allowed here: it makes OpenNMS run a command or send the event elsewhere."
                    + " Add it in the Event Configuration page if you really need it.");
        } else if (!NS.equals(e.getNamespaceURI())) {
            problems.add("Element <" + e.getNodeName() + "> is not part of the event configuration.");
        }
        final NamedNodeMap attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            final Node a = attrs.item(i);
            if (unsafe(a.getNodeValue())) {
                problems.add("The " + a.getNodeName() + " attribute of <" + e.getLocalName() + "> contains HTML that could run in a browser (scripts, event handlers or javascript: links).");
            }
        }
        final NodeList kids = e.getChildNodes();
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < kids.getLength(); i++) {
            final Node k = kids.item(i);
            if (k.getNodeType() == Node.ELEMENT_NODE) walk((Element) k, problems);
            else if (k.getNodeType() == Node.TEXT_NODE || k.getNodeType() == Node.CDATA_SECTION_NODE) text.append(k.getNodeValue());
            else if (k.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) problems.add("Processing instructions (<?...?>) are not allowed.");
        }
        if (unsafe(text.toString())) {
            problems.add("<" + e.getLocalName() + "> contains HTML that could run in a browser (scripts, event handlers or javascript: links).");
        }
    }

    /** True for text that would run script when shown as HTML, also when hidden behind character references. */
    static boolean unsafe(String s) {
        if (s == null || s.isEmpty()) return false;
        String t = s;
        for (int round = 0; round < 3 && (t.indexOf('&') >= 0); round++) t = decodeEntities(t);
        // browsers ignore control characters and whitespace inside a URL scheme: java\tscript:
        final String squeezed = t.replaceAll("[\\x00-\\x20]+", "");
        return ACTIVE_HTML.matcher(t).find() || ACTIVE_HTML.matcher(squeezed).find();
    }

    private static String decodeEntities(String s) {
        final Matcher m = NUMERIC_ENTITY.matcher(s);
        final StringBuilder b = new StringBuilder();
        while (m.find()) {
            final String g = m.group(1);
            int cp;
            try {
                cp = g.charAt(0) == 'x' || g.charAt(0) == 'X' ? Integer.parseInt(g.substring(1), 16) : Integer.parseInt(g);
            } catch (NumberFormatException e) {
                cp = '?';
            }
            m.appendReplacement(b, Matcher.quoteReplacement(Character.isValidCodePoint(cp) ? new String(Character.toChars(cp)) : "?"));
        }
        m.appendTail(b);
        return b.toString().replaceAll("(?i)&lt;?", "<").replaceAll("(?i)&gt;?", ">").replaceAll("(?i)&colon;", ":")
                .replaceAll("(?i)&tab;", "\t").replaceAll("(?i)&newline;", "\n").replaceAll("(?i)&quot;?", "\"").replaceAll("(?i)&amp;?", "&");
    }

    private static Document parse(String xml) throws Exception {
        final DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        // Required: a parser that can't refuse DOCTYPEs is not used at all (the check then fails, nothing is added).
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        // Extra hardening; not every parser (OpenNMS ships its own in Karaf) knows every switch.
        optional(() -> f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true));
        optional(() -> f.setFeature("http://xml.org/sax/features/external-general-entities", false));
        optional(() -> f.setFeature("http://xml.org/sax/features/external-parameter-entities", false));
        optional(() -> f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false));
        optional(() -> f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, ""));
        optional(() -> f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, ""));
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        final DocumentBuilder b = f.newDocumentBuilder();
        b.setErrorHandler(null);
        return b.parse(new InputSource(new StringReader(xml)));
    }

    private Schema schema() throws Exception {
        Schema s = schema;
        if (s == null) {
            synchronized (this) {
                if (schema == null) {
                    if (!Files.isReadable(xsd)) throw new IllegalStateException(xsd + " not found");
                    final SchemaFactory sf = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
                    optional(() -> sf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true));
                    optional(() -> sf.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, ""));
                    optional(() -> sf.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "file"));
                    schema = sf.newSchema(xsd.toFile());
                }
                s = schema;
            }
        }
        return s;
    }

    private interface Setting {
        void apply() throws Exception;
    }

    private static void optional(Setting s) {
        try {
            s.apply();
        } catch (Exception | AbstractMethodError e) {
            // not supported by this parser
        }
    }

    private static List<Element> children(Element parent, String name) {
        final List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el && NS.equals(el.getNamespaceURI()) && name.equals(el.getLocalName())) out.add(el);
        }
        return out;
    }

    private static List<String> sortedSeverities() {
        return List.of("Indeterminate", "Cleared", "Normal", "Warning", "Minor", "Major", "Critical");
    }

    private static String where(SAXParseException e) {
        return e.getLineNumber() > 0 ? " (line " + e.getLineNumber() + ")" : "";
    }

    private static String clean(String m) {
        if (m == null) return "unknown error";
        if (m.contains("DOCTYPE")) return "DOCTYPE declarations (<!DOCTYPE …>) are not allowed";
        // "cvc-complex-type.2.4.a: Invalid content ..." -> drop the spec code, mention the namespace once
        return m.replaceFirst("^cvc-[\\w.-]+:\\s*", "").replace("\"" + NS + "\":", "").replace("{" + NS + "}", "")
                .replace('\n', ' ').trim();
    }
}
