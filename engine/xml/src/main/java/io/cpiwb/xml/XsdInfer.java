package io.cpiwb.xml;

import io.cpiwb.core.Diagnostic;
import io.cpiwb.core.Json;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Validator;
import java.io.StringReader;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Derives a draft XML Schema (XSD 1.0) from sample documents. This is a heuristic of our own, not CPI behaviour:
 * occurrences come from the samples, types are guessed from the text, and the order of child elements becomes a
 * {@code sequence} unless the samples contradict it (then a repeating {@code choice}). One namespace per schema.
 */
final class XsdInfer {

    private static final String XS = XMLConstants.W3C_XML_SCHEMA_NS_URI;
    private static final String XSI = XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI;
    private static final Pattern INTEGER = Pattern.compile("-?(0|[1-9][0-9]*)");
    private static final Pattern DECIMAL = Pattern.compile("-?(0|[1-9][0-9]*)\\.[0-9]+");
    private static final Pattern DATE = Pattern.compile("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}"); // XSD 1.0 has no year 0
    private static final Pattern DATE_TIME = Pattern.compile("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})?");

    /** Request: {@code {"samples": ["<Order>…</Order>", …]}}; the names say where each sample came from. */
    Map<String, Object> run(List<String> given, List<String> names) {
        List<String> samples = given.stream().map(io.cpiwb.core.TextFiles::withoutBom).toList();
        long t0 = System.nanoTime();
        List<Diagnostic> diags = new ArrayList<>();
        Json.Obj result = Json.o().with("samples", samples.size());
        String schema = null;
        try {
            if (samples.isEmpty()) {
                throw new IllegalArgumentException("Give at least one XML sample.");
            }
            List<Document> docs = new ArrayList<>();
            for (int i = 0; i < samples.size(); i++) {
                docs.add(parse(samples.get(i), names.get(i)));
            }
            schema = infer(docs, diags);
            check(schema, samples, names, diags);
            if (samples.size() == 1) {
                diags.add(Diagnostic.warning("From one sample: every element and attribute in it is required, and an "
                        + "element is repeatable only if it repeats there. More samples make occurrences more accurate."));
            }
            diags.add(Diagnostic.info("A draft: types are guessed from the values (e.g. 00123 stays a string), "
                    + "occurrences and order come from the samples only. Review it before using it in CPI."));
            result.with("ok", diags.stream().noneMatch(d -> d.getSeverity() == Diagnostic.Severity.ERROR));
        } catch (IllegalArgumentException e) {
            diags.add(Diagnostic.error(e.getMessage()));
            result.with("ok", false);
        }
        if (schema != null) {
            result.with("schema", schema);
        }
        List<Object> all = new ArrayList<>();
        diags.forEach(d -> all.add(d.toJson()));
        return result.with("diagnostics", all)
                .with("timing", Json.o().with("totalMs", (System.nanoTime() - t0) / 1_000_000.0));
    }

    /** Samples are read and nothing else: a DOCTYPE is refused, so no DTD or external entity is loaded. */
    private static Document parse(String text, String name) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new InputSource(new StringReader(text)));
        } catch (SAXParseException e) {
            throw new IllegalArgumentException(name + " is not well-formed XML (line " + e.getLineNumber() + "): " + e.getMessage());
        } catch (Exception e) {
            throw new IllegalArgumentException(name + " cannot be read as XML: " + e.getMessage());
        }
    }

    /** The derived schema must accept every sample; if not, the inferrer is wrong and says so. */
    private static void check(String schema, List<String> samples, List<String> names, List<Diagnostic> diags) {
        try {
            Validator v = javax.xml.validation.SchemaFactory.newDefaultInstance()
                    .newSchema(new StreamSource(new StringReader(schema))).newValidator();
            for (int i = 0; i < samples.size(); i++) {
                try {
                    v.validate(new StreamSource(new StringReader(samples.get(i))));
                } catch (Exception e) {
                    diags.add(Diagnostic.error("The draft does not accept " + names.get(i) + ": " + e.getMessage()));
                }
            }
        } catch (Exception e) {
            diags.add(Diagnostic.error("The draft is no valid schema: " + e.getMessage()));
        }
    }

    // ---- model ----

    private static final class Type {
        boolean bool = true, integer = true, decimal = true, date = true, dateTime = true;
        int values;

        void add(String raw) {
            String v = raw.trim();
            values++;
            bool &= v.equals("true") || v.equals("false");
            integer &= INTEGER.matcher(v).matches();
            decimal &= INTEGER.matcher(v).matches() || DECIMAL.matcher(v).matches();
            date &= DATE.matcher(v).matches() && parses(() -> LocalDate.parse(v));
            dateTime &= DATE_TIME.matcher(v).matches()
                    && (parses(() -> OffsetDateTime.parse(v)) || parses(() -> LocalDateTime.parse(v)));
        }

        String name() {
            if (values == 0) return "xs:string";
            if (bool) return "xs:boolean";
            if (integer) return "xs:integer";
            if (decimal) return "xs:decimal";
            if (dateTime) return "xs:dateTime";
            if (date) return "xs:date";
            return "xs:string";
        }

        private static boolean parses(Runnable r) {
            try {
                r.run();
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }
    }

    private static final class Occurs {
        int seenIn, min = Integer.MAX_VALUE, max;
    }

    private static final class ElementModel {
        final String name;
        int instances;
        int withContent; // without the nil ones: their content says nothing
        boolean nonBlankText, nillable, unordered;
        final Set<String> attributeNamespaces = new java.util.TreeSet<>();
        final Type text = new Type();
        final Map<String, ElementModel> children = new LinkedHashMap<>();
        final Map<String, Occurs> occurs = new HashMap<>();
        final Set<String> before = new HashSet<>();
        final Set<List<String>> orders = new HashSet<>(); // already in before: rows of a table repeat one order
        final Map<String, Type> attributes = new LinkedHashMap<>();
        final Map<String, Integer> attributeSeen = new HashMap<>();

        ElementModel(String name) {
            this.name = name;
        }
    }

    private static String infer(List<Document> docs, List<Diagnostic> diags) {
        String targetNs = null;
        Boolean qualified = null;
        Map<String, ElementModel> roots = new LinkedHashMap<>();
        Set<String> warned = new LinkedHashSet<>();
        for (int i = 0; i < docs.size(); i++) {
            Element root = docs.get(i).getDocumentElement();
            String ns = root.getNamespaceURI();
            if (i > 0 && !Objects.equals(ns, targetNs)) {
                throw new IllegalArgumentException("The samples' root elements are in different namespaces ("
                        + label(targetNs) + ", " + label(ns) + "): derive one schema per namespace.");
            }
            targetNs = ns;
            qualified = checkNamespaces(root, ns, qualified);
            roots.computeIfAbsent(root.getLocalName(), ElementModel::new);
            visit(root, roots.get(root.getLocalName()), warned);
        }
        warned.forEach(w -> diags.add(Diagnostic.warning(w)));

        StringBuilder out = new StringBuilder();
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        out.append("<!-- Draft derived from ").append(docs.size()).append(docs.size() == 1 ? " sample" : " samples")
                .append(" by CPI Workbench: review occurrences and types. -->\n");
        out.append("<xs:schema xmlns:xs=\"").append(XS).append('"');
        if (targetNs != null) {
            out.append(" targetNamespace=\"").append(escape(targetNs)).append('"');
            if (Boolean.TRUE.equals(qualified)) {
                out.append(" elementFormDefault=\"qualified\"");
            }
        }
        out.append(">\n");
        for (ElementModel m : roots.values()) {
            element(out, m, null, 1, diags);
        }
        out.append("</xs:schema>\n");
        return out.toString();
    }

    /** Descendants are all in the root's namespace (qualified) or, below a namespaced root, all in none. */
    private static Boolean checkNamespaces(Element root, String ns, Boolean qualified) {
        List<Element> stack = new ArrayList<>(childElements(root));
        while (!stack.isEmpty()) {
            Element e = stack.remove(stack.size() - 1);
            String own = e.getNamespaceURI();
            boolean q;
            if (Objects.equals(own, ns)) {
                q = true;
            } else if (own == null) {
                q = false;
            } else {
                throw new IllegalArgumentException("<" + e.getTagName() + "> is in another namespace (" + own
                        + ") than the root (" + label(ns) + "): only one namespace per schema is derived.");
            }
            if (ns != null) {
                if (qualified != null && qualified != q) {
                    throw new IllegalArgumentException("Some child elements are in the namespace " + ns
                            + " and some in none: only one namespace per schema is derived.");
                }
                qualified = q;
            }
            stack.addAll(childElements(e));
        }
        return qualified;
    }

    private static void visit(Element e, ElementModel m, Set<String> warned) {
        m.instances++;
        boolean nil = false;
        NamedNodeMap attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Attr a = (Attr) attrs.item(i);
            String ns = a.getNamespaceURI();
            if (XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(ns)) {
                continue;
            }
            if (XSI.equals(ns)) {
                if ("nil".equals(a.getLocalName())) {
                    m.nillable = true;
                    nil = a.getValue().trim().equals("true") || a.getValue().trim().equals("1");
                } else if ("type".equals(a.getLocalName())) {
                    warned.add("xsi:type on <" + e.getTagName() + "> is not reflected in the draft.");
                }
                continue;
            }
            if (ns != null) {
                m.attributeNamespaces.add(ns);
                warned.add("Attributes in a namespace (" + a.getName() + " on <" + e.getTagName()
                        + ">) are allowed but not declared: xs:anyAttribute.");
                continue;
            }
            m.attributes.computeIfAbsent(a.getLocalName(), k -> new Type()).add(a.getValue());
            m.attributeSeen.merge(a.getLocalName(), 1, Integer::sum);
        }

        if (nil) {
            return;
        }
        m.withContent++;
        StringBuilder text = new StringBuilder();
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
                text.append(c.getNodeValue());
            }
        }
        List<Element> kids = childElements(e);
        if (!text.toString().trim().isEmpty()) {
            m.nonBlankText = true;
        }
        if (kids.isEmpty()) {
            m.text.add(text.toString());
        }

        Map<String, Integer> counts = new LinkedHashMap<>();
        List<String> runs = new ArrayList<>();
        for (Element k : kids) {
            String name = k.getLocalName();
            if (runs.isEmpty() || !runs.get(runs.size() - 1).equals(name)) {
                if (runs.contains(name)) {
                    m.unordered = true; // A B A: no sequence can say that
                } else {
                    runs.add(name);
                }
            }
            counts.merge(name, 1, Integer::sum);
            visit(k, m.children.computeIfAbsent(name, ElementModel::new), warned);
        }
        boolean known = !m.orders.add(runs);
        for (int i = 0; !known && i < runs.size(); i++) {
            for (int j = i + 1; j < runs.size(); j++) {
                m.before.add(runs.get(i) + '\u0000' + runs.get(j));
            }
        }
        counts.forEach((name, n) -> {
            Occurs o = m.occurs.computeIfAbsent(name, k -> new Occurs());
            o.seenIn++;
            o.min = Math.min(o.min, n);
            o.max = Math.max(o.max, n);
        });
    }

    /** The children in an order every sample keeps, or null if the samples disagree. */
    private static List<String> order(ElementModel m) {
        if (m.unordered) {
            return null;
        }
        List<String> left = new ArrayList<>(m.children.keySet());
        List<String> sorted = new ArrayList<>();
        while (!left.isEmpty()) {
            String next = null;
            for (String c : left) {
                boolean free = left.stream().noneMatch(o -> !o.equals(c) && m.before.contains(o + '\u0000' + c));
                if (free) {
                    next = c;
                    break;
                }
            }
            if (next == null) {
                return null;
            }
            sorted.add(next);
            left.remove(next);
        }
        return sorted;
    }

    private static void element(StringBuilder out, ElementModel m, Occurs occurs, int depth, List<Diagnostic> diags) {
        indent(out, depth).append("<xs:element name=\"").append(m.name).append('"');
        if (occurs != null) {
            if (occurs.min == 0) {
                out.append(" minOccurs=\"0\"");
            }
            if (occurs.max > 1) {
                out.append(" maxOccurs=\"unbounded\"");
            }
        }
        if (m.nillable) {
            out.append(" nillable=\"true\"");
        }
        boolean leaf = m.children.isEmpty();
        if (leaf && m.attributes.isEmpty() && m.attributeNamespaces.isEmpty()) {
            out.append(" type=\"").append(m.text.name()).append("\"/>\n");
            return;
        }
        out.append(">\n");
        indent(out, depth + 1).append("<xs:complexType").append(!leaf && m.nonBlankText ? " mixed=\"true\"" : "").append(">\n");
        int attrDepth = depth + 2;
        if (leaf) {
            indent(out, depth + 2).append("<xs:simpleContent>\n");
            indent(out, depth + 3).append("<xs:extension base=\"").append(m.text.name()).append("\">\n");
            attrDepth = depth + 4;
        } else {
            List<String> order = order(m);
            if (order == null) {
                diags.add(Diagnostic.warning("The children of <" + m.name + "> come in different orders in the samples: "
                        + "a repeating xs:choice instead of an xs:sequence, so occurrences are not checked there."));
                indent(out, depth + 2).append("<xs:choice minOccurs=\"0\" maxOccurs=\"unbounded\">\n");
                for (ElementModel c : m.children.values()) {
                    element(out, c, null, depth + 3, diags);
                }
                indent(out, depth + 2).append("</xs:choice>\n");
            } else {
                indent(out, depth + 2).append("<xs:sequence>\n");
                for (String name : order) {
                    Occurs o = m.occurs.get(name);
                    if (o.seenIn < m.withContent) {
                        o.min = 0;
                    }
                    element(out, m.children.get(name), o, depth + 3, diags);
                }
                indent(out, depth + 2).append("</xs:sequence>\n");
            }
        }
        for (Map.Entry<String, Type> a : m.attributes.entrySet()) {
            indent(out, attrDepth).append("<xs:attribute name=\"").append(a.getKey()).append("\" type=\"")
                    .append(a.getValue().name()).append('"')
                    .append(m.attributeSeen.get(a.getKey()) == m.instances ? " use=\"required\"" : "").append("/>\n");
        }
        if (!m.attributeNamespaces.isEmpty()) {
            indent(out, attrDepth).append("<xs:anyAttribute namespace=\"")
                    .append(escape(String.join(" ", m.attributeNamespaces))).append("\" processContents=\"skip\"/>\n");
        }
        if (leaf) {
            indent(out, depth + 3).append("</xs:extension>\n");
            indent(out, depth + 2).append("</xs:simpleContent>\n");
        }
        indent(out, depth + 1).append("</xs:complexType>\n");
        indent(out, depth).append("</xs:element>\n");
    }

    private static List<Element> childElements(Element e) {
        List<Element> list = new ArrayList<>();
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element) {
                list.add((Element) c);
            }
        }
        return list;
    }

    private static StringBuilder indent(StringBuilder out, int depth) {
        return out.append("  ".repeat(depth));
    }

    private static String label(String ns) {
        return ns == null ? "no namespace" : ns;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }
}
