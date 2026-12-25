package io.cpiwb.core;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/**
 * The headers and exchange properties a Message Mapping reads and sets. The {@code .mmap} format is not documented;
 * what is read here is what SAP's published exports show (plan F72): each function call is a
 * {@code brick type="Func"} with its library {@code fns} ({@code dflt}: SAP's own functions) and name {@code fname},
 * its arguments are {@code arg} elements numbered by {@code pin} (0 when absent), a {@code brick} without a type
 * stands for the one with its {@code object_uid}. The mapping is not run: a name counts when it is a constant.
 * <ul>
 * <li>SAP's {@code getHeader} and {@code getProperty} read the name their argument gives.
 * <li>A custom function's script is read as text, as the script steps' are: from the function's declaration to the
 * next one, with the functions of the same script it calls. A name is a literal there, or a parameter of the
 * called function, whose value the mapping gives.
 * </ul>
 * A name that is neither goes to {@link Result#problems}: silence would say that nothing reads it.
 */
final class MappingVariables {

    /** A header or property ({@code kind}) the mapping reads or sets ({@code list}: reads or sets). */
    record Use(String kind, String list, String name, String how) {
    }

    /** @param problems what could not be read: a file and why */
    record Result(Set<Use> uses, Set<Problem> problems) {
    }

    record Problem(String file, String error) {
    }

    /** Unpacked size a compressed mapping may have; SAP's largest published one is 3 MB. */
    private static final int MAX_UNPACKED = 64 * 1024 * 1024;

    /** A function's declaration at the start of a line: modifiers and type, name, parameters. */
    private static final Pattern DECLARATION = Pattern.compile(
            "(?m)^[ \\t]*((?:[\\w.\\[\\]<>,?]+[ \\t]+){1,8})(\\w+)[ \\t]*\\(([^(){}]*)\\)\\s*(?:throws\\s[^{};()]*)?\\{");
    /** Words that make a line look like a declaration but start a statement. */
    private static final Set<String> STATEMENT = Set.of("else", "return", "new", "case", "throw", "assert", "in", "do",
            "if", "for", "while", "switch", "catch", "synchronized", "try");
    /** {@code context.getHeader(}; what follows is the name. */
    private static final Pattern CONTEXT_CALL = Pattern.compile("\\.\\s*(get|set)(Header|Property)\\s*\\(\\s*");
    private static final Pattern LITERAL = Pattern.compile("(['\"])([^'\"\\\\$]+)\\1\\s*[,)]");
    /** A parameter as it is, or the first value of a {@code String[]} one. */
    private static final Pattern PARAMETER = Pattern.compile("([A-Za-z_]\\w*)\\s*(?:\\[\\s*0\\s*]\\s*)?[,)]");
    /** Comments that take whole lines; one behind code is left (its start may be part of a string). */
    private static final Pattern COMMENT_LINES = Pattern.compile("(?ms)^[ \\t]*(?://[^\\n]*|/\\*.*?\\*/)");

    private final String file;
    private final Result result = new Result(new LinkedHashSet<>(), new LinkedHashSet<>());

    private MappingVariables(String file) {
        this.file = file;
    }

    /** @param scripts the project's paths of the scripts the mapping uses, as {@code iflow.steps} lists them */
    static Result read(Path projectRoot, String mmap, List<?> scripts) {
        MappingVariables v = new MappingVariables(mmap.substring(mmap.lastIndexOf('/') + 1));
        try {
            Document doc = parse(Files.readAllBytes(ProjectPaths.checked(projectRoot, projectRoot.resolve(mmap))));
            List<Element> roots = contents(doc);
            if (roots.isEmpty()) {
                throw new IOException("it has no field mappings in the known form");
            }
            Map<String, Function> functions = new HashMap<>();
            for (Element root : roots) {
                v.calls(root, projectRoot, scripts, functions);
            }
        } catch (Exception e) {
            v.result.problems.add(new Problem(mmap, e.getMessage()));
        }
        return v.result;
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var builder = f.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler()); // throws, without printing to stderr
        return builder.parse(new InputSource(new ByteArrayInputStream(xml)));
    }

    /**
     * The {@code transformation} elements. Four of SAP's published mappings keep theirs compressed: MetaData holds a
     * {@code blob type="zip"} whose text is {@code !zip!} and the Base64 of a ZIP, in which another ZIP holds the XML.
     */
    private static List<Element> contents(Document doc) throws Exception {
        List<Element> out = elements(doc.getElementsByTagNameNS("*", "transformation"));
        if (!out.isEmpty()) {
            return out;
        }
        for (Element meta : elements(doc.getElementsByTagNameNS("*", "MetaData"))) {
            for (Element blob : elements(meta.getElementsByTagNameNS("*", "blob"))) {
                String text = blob.getTextContent().replaceAll("\\s", "");
                if (text.startsWith("!zip!")) {
                    byte[] data = Base64.getMimeDecoder().decode(text.substring("!zip!".length()));
                    for (int depth = 0; depth < 3 && data.length > 1 && data[0] == 'P' && data[1] == 'K'; depth++) {
                        data = firstEntry(data);
                    }
                    out.addAll(elements(parse(data).getElementsByTagNameNS("*", "transformation")));
                }
            }
        }
        return out;
    }

    private static byte[] firstEntry(byte[] zip) throws IOException {
        try (InputStream raw = new ByteArrayInputStream(zip); ZipInputStream in = new ZipInputStream(raw)) {
            if (in.getNextEntry() == null) {
                throw new IOException("its compressed content is empty");
            }
            byte[] data = in.readNBytes(MAX_UNPACKED + 1);
            if (data.length > MAX_UNPACKED) {
                throw new IOException("its compressed content is larger than " + MAX_UNPACKED / 1024 / 1024 + " MB");
            }
            return data;
        }
    }

    private void calls(Element transformation, Path projectRoot, List<?> scripts, Map<String, Function> functions) {
        List<Element> bricks = elements(transformation.getElementsByTagNameNS("*", "brick"));
        Map<String, Element> shared = new HashMap<>();
        for (Element b : bricks) {
            if (b.hasAttribute("type") && b.hasAttribute("object_uid")) {
                shared.put(b.getAttribute("object_uid"), b);
            }
        }
        for (Element b : bricks) {
            if (!"Func".equals(b.getAttribute("type"))) {
                continue;
            }
            String library = b.getAttribute("fns");
            String name = b.getAttribute("fname");
            if ("dflt".equals(library)) {
                if (name.equals("getHeader") || name.equals("getProperty")) {
                    use("get", name.substring(3), constant(argument(b, 0), shared), file + ": " + name, file, name);
                }
                continue;
            }
            Function f = functions.computeIfAbsent(library + "\u0000" + name,
                    k -> function(projectRoot, scripts, library, name));
            if (f == null) {
                continue; // the problem is named once
            }
            String how = file + ": " + name + " in " + f.script;
            for (String[] call : f.calls) {
                int parameter = call[2] == null ? -1 : f.parameters.indexOf(call[2]);
                String value = call[3] != null ? call[3]
                        : parameter < 0 ? null : constant(argument(b, parameter), shared);
                use(call[0], call[1], value, how, f.script, name);
            }
        }
    }

    private void use(String access, String kind, String name, String how, String where, String function) {
        if (name == null) {
            result.problems.add(new Problem(where, where.equals(file)
                    ? "the name given to " + function + " is not a constant"
                    : function + " calls " + access + kind + " with a name that could not be followed (used by " + file + ")"));
        } else if (!name.isBlank()) {
            result.uses.add(new Use(kind.equals("Header") ? "header" : "property", access.equals("set") ? "sets" : "reads",
                    name.trim(), how));
        }
    }

    /** The brick on an input of a function; null without one. */
    private static Element argument(Element function, int pin) {
        for (Element arg : children(function, "arg")) {
            String at = arg.getAttribute("pin");
            if (at.equals(String.valueOf(pin)) || at.isEmpty() && pin == 0) {
                List<Element> bricks = children(arg, "brick");
                return bricks.isEmpty() ? null : bricks.get(0);
            }
        }
        return null;
    }

    /** The value of a Constant (empty when it has none), null for anything else. */
    private static String constant(Element brick, Map<String, Element> shared) {
        Element b = brick != null && !brick.hasAttribute("type") ? shared.get(brick.getAttribute("object_uid")) : brick;
        if (b == null || !"dflt".equals(b.getAttribute("fns")) || !"const".equals(b.getAttribute("fname"))) {
            return null;
        }
        for (Element bindings : children(b, "bindings")) {
            for (Element param : children(bindings, "param")) {
                if ("value".equals(param.getAttribute("name"))) {
                    return param.getTextContent();
                }
            }
        }
        return "";
    }

    // ------------------------------------------------------------------ custom functions

    /** @param calls access (get, set), kind (Header, Property), the parameter that holds the name or the name itself */
    private record Function(String script, List<String> parameters, List<String[]> calls) {
    }

    private record Declared(String name, List<String> parameters, String body) {
    }

    private Function function(Path projectRoot, List<?> scripts, String library, String name) {
        String path = scripts.stream().map(String::valueOf).filter(s -> {
            String script = s.substring(s.lastIndexOf('/') + 1);
            int dot = script.lastIndexOf('.');
            return (dot < 0 ? script : script.substring(0, dot)).equals(library);
        }).findFirst().orElse(null);
        if (path == null) {
            result.problems.add(new Problem(library, "the script of " + name + " is not in the project (used by " + file + ")"));
            return null;
        }
        String script = path.substring(path.lastIndexOf('/') + 1);
        List<Declared> declared;
        try {
            declared = declarations(TextFiles.read(ProjectPaths.checked(projectRoot, projectRoot.resolve(path))));
        } catch (IOException | RuntimeException e) {
            result.problems.add(new Problem(path, e.getMessage()));
            return null;
        }
        Declared called = declared.stream().filter(d -> d.name.equals(name)).findFirst().orElse(null);
        if (called == null) {
            result.problems.add(new Problem(path, "it has no function " + name + " (used by " + file + ")"));
            return null;
        }
        List<String[]> calls = new ArrayList<>();
        Set<Declared> seen = new LinkedHashSet<>();
        collect(called, called, declared, seen, calls);
        return new Function(script, called.parameters, calls);
    }

    /** The accesses of a function and of those it calls in the same script; only its own parameters are followed. */
    private static void collect(Declared d, Declared called, List<Declared> all, Set<Declared> seen, List<String[]> out) {
        if (!seen.add(d)) {
            return;
        }
        Matcher m = CONTEXT_CALL.matcher(d.body);
        while (m.find()) {
            Matcher literal = LITERAL.matcher(d.body).region(m.end(), d.body.length());
            Matcher parameter = PARAMETER.matcher(d.body).region(m.end(), d.body.length());
            out.add(new String[] {m.group(1), m.group(2),
                    d == called && parameter.lookingAt() ? parameter.group(1) : null,
                    literal.lookingAt() ? literal.group(2) : null});
        }
        for (Declared other : all) {
            if (Pattern.compile("(?<![\\w.])" + Pattern.quote(other.name) + "\\s*\\(").matcher(d.body).find()) {
                collect(other, called, all, seen, out);
            }
        }
    }

    private static List<Declared> declarations(String script) {
        String text = COMMENT_LINES.matcher(script).replaceAll("");
        List<Declared> out = new ArrayList<>();
        String name = null;
        List<String> parameters = null;
        int body = 0;
        Matcher m = DECLARATION.matcher(text);
        while (m.find()) {
            if (STATEMENT.contains(m.group(2)) || List.of(m.group(1).trim().split("\\s+")).stream().anyMatch(STATEMENT::contains)) {
                continue;
            }
            if (name != null) {
                out.add(new Declared(name, parameters, text.substring(body, m.start())));
            }
            name = m.group(2);
            parameters = parameters(m.group(3));
            body = m.end();
        }
        if (name != null) {
            out.add(new Declared(name, parameters, text.substring(body)));
        }
        return out;
    }

    /** The names in {@code String[] values, Output output, MappingContext context}. */
    private static List<String> parameters(String list) {
        List<String> out = new ArrayList<>();
        for (String p : list.replaceAll("<[^>]*>", "").split(",")) {
            String declaration = p.replaceAll("=.*", "").replaceAll("\\[\\s*]", " ").trim();
            if (!declaration.isEmpty()) {
                out.add(declaration.substring(declaration.lastIndexOf(' ') + 1).trim());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ DOM

    private static List<Element> elements(NodeList nodes) {
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            out.add((Element) nodes.item(i));
        }
        return out;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) {
                out.add(e);
            }
        }
        return out;
    }
}
