package io.cpiwb.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where-used and parameter overview over the imported iFlows ({@code iflow.index}, {@code iflow.search}): every
 * property value of every element, adapter and route, the files the steps use and the externalized parameters. It
 * reads the exports only (the same reading as {@link IflowModel} and {@link IflowImport}); nothing here is CPI
 * behaviour, and nothing connects to a tenant. The app's Where used tab and the MCP tool {@code iflow_where_used}
 * both call it, so they cannot disagree.
 */
public final class IflowIndex {

    /** Externalized parameters in property values: {@code {{name}}}. */
    private static final Pattern PARAM = Pattern.compile("\\{\\{([^{}]+)}}");
    /** Keys that describe the editor's component, not the configuration: left out of the index. */
    private static final Set<String> SKIPPED = Set.of("cmdVariantUri", "componentVersion", "componentNS", "componentSWCVName",
            "componentSWCVId");

    private IflowIndex() {
    }

    /**
     * The kind of an adapter property by its key, where public exports show what the key holds (docs/plan.md F69): an
     * address (host, URL, path), a credential alias, a queue or a key alias. The same key means different things in
     * different adapters ({@code alias} is a credential in OData and SuccessFactors, a data source in JDBC), so the
     * table is per adapter. Keys not listed are searched like any other property.
     */
    static String kindOf(String adapter, String key) {
        Map<String, String> keys = ADAPTER_KEYS.get(adapter);
        return keys == null ? null : keys.get(key);
    }

    private static final String ADDRESS = "address", CREDENTIAL = "credential", QUEUE = "queue", KEY = "key";

    /** Adapter (ComponentType) to property key to kind, from 384 iFlows of SAP's integration recipes and 59 others (F69). */
    private static final Map<String, Map<String, String>> ADAPTER_KEYS = Map.ofEntries(
            Map.entry("SFTP", Map.of("host", ADDRESS, "path", ADDRESS, "credential_name", CREDENTIAL, "privateKeyAlias", KEY)),
            Map.entry("PollingSFTP", Map.of("host", ADDRESS, "path", ADDRESS, "credential_name", CREDENTIAL, "privateKeyAlias", KEY)),
            Map.entry("FTP", Map.of("host", ADDRESS, "path", ADDRESS, "credential_name", CREDENTIAL)),
            Map.entry("HTTPS", Map.of("urlPath", ADDRESS)),
            Map.entry("HTTP", Map.of("httpAddressWithoutQuery", ADDRESS, "credentialName", CREDENTIAL, "privateKeyAlias", KEY)),
            Map.entry("SOAP", Map.ofEntries(Map.entry("address", ADDRESS), Map.entry("soapWsdlURL", ADDRESS),
                    Map.entry("credentialName", CREDENTIAL), Map.entry("UserNameTokenCredentialName", CREDENTIAL),
                    Map.entry("WsdlUserNameTokenCredentialName", CREDENTIAL), Map.entry("privateKeyAlias", KEY),
                    Map.entry("PrivateKeyAliasSigning", KEY), Map.entry("PublicKeyAliasEncryption", KEY),
                    Map.entry("PrivateKeyAliasResponseSigning", KEY), Map.entry("PublicKeyAliasResponseEncryption", KEY))),
            Map.entry("HCIOData", Map.of("address", ADDRESS, "alias", CREDENTIAL, "odataCertAuthPrivateKeyAlias", KEY)),
            Map.entry("SuccessFactors", Map.of("address", ADDRESS, "alias", CREDENTIAL)),
            Map.entry("JMS", Map.of("QueueName_inbound", QUEUE, "QueueName_outbound", QUEUE)),
            Map.entry("ProcessDirect", Map.of("address", ADDRESS)),
            Map.entry("Mail", Map.of("server", ADDRESS, "user", CREDENTIAL, "tokenCredential", CREDENTIAL)),
            Map.entry("IDOC", Map.of("address", ADDRESS, "credentialName", CREDENTIAL, "privateKeyAlias", KEY)),
            Map.entry("AS2", Map.ofEntries(Map.entry("address", ADDRESS), Map.entry("receipientURL", ADDRESS),
                    Map.entry("mdnTargetURL", ADDRESS), Map.entry("mdnUserCredentialAlias", CREDENTIAL),
                    Map.entry("userCredentialAlias", CREDENTIAL), Map.entry("privateKeyAlias", KEY),
                    Map.entry("privateKeyAliasForDecryption", KEY), Map.entry("privateKeyAliasForMDNSigning", KEY),
                    Map.entry("mdnPrivateKeyAlias", KEY), Map.entry("publicKeyAliasForVerification", KEY),
                    Map.entry("privateKeyAliasForSigning", KEY), Map.entry("publicKeyAliasForEncryption", KEY),
                    Map.entry("publicKeyAliasForMDNVerification", KEY))),
            Map.entry("AMQP", Map.of("host", ADDRESS, "path", ADDRESS, "credentialName", CREDENTIAL, "destinationName", QUEUE)),
            Map.entry("RFC", Map.of("destination", ADDRESS)),
            Map.entry("XI", Map.of("Address", ADDRESS, "Address_inbound", ADDRESS, "BasicAuthCredentialName", CREDENTIAL,
                    "ClientCertificateAlias", KEY)),
            Map.entry("AdvancedEventMesh", Map.of("host", ADDRESS, "queueName", QUEUE, "topicEndpointName", QUEUE,
                    "destinationName", QUEUE)));

    /** {@code iflow.index}: per iFlow its entries and parameters. */
    public static Map<String, Object> index(Path projectRoot) throws IOException {
        List<Object> out = new ArrayList<>();
        Map<String, Json.Obj> links = new TreeMap<>();
        for (IflowEntries e : read(projectRoot)) {
            // A broken parameters.prop or .propdef is this iFlow's error; the other iFlows keep their parameters.
            List<Object> parameters = List.of();
            Properties values = new Properties();
            String error = e.error;
            try {
                if (e.modelRead) {
                    values = values(projectRoot, e);
                    parameters = parameters(projectRoot, e, values);
                }
            } catch (IOException | RuntimeException x) {
                // The steps read the same parameters.prop: its error is the cause, not a second one.
                String msg = "Cannot read the parameters: " + x.getMessage();
                error = e.modelRead ? msg : error + " " + msg;
            }
            List<Object> scriptsUnread = new ArrayList<>();
            out.add(Json.o().with("iflow", e.iflow).with("name", e.name).with("file", e.file).with("error", error)
                    .with("allowedHeaders", e.allowedHeaders == null ? null : resolve(e.allowedHeaders, values))
                    .with("entries", e.entries).with("parameters", parameters)
                    .with("variables", variables(projectRoot, e, values, scriptsUnread)).with("scriptsUnread", scriptsUnread));
            endpoints(e, values, links);
        }
        fromCallers(out, links);
        return Json.o().with("iflows", out).with("parameterValues", differingValues(out)).with("links", linkList(links));
    }

    /**
     * The parameter names that iFlows give different values, each value once with the iFlows that give it; such a
     * parameter gets {@code differs}. A hint for a package's iFlows, not an error: iFlows may use one name for
     * different things. Grouped per name, so n iFlows with n values give n entries, not n × (n − 1) (review F06).
     */
    @SuppressWarnings("unchecked")
    static List<Object> differingValues(List<Object> iflows) {
        Map<String, Map<String, List<Object>>> byName = new TreeMap<>(); // name -> value -> iFlows
        for (Object i : iflows) {
            Map<String, Object> iflow = (Map<String, Object>) i;
            for (Object p : (List<Object>) iflow.get("parameters")) {
                Object value = ((Map<String, Object>) p).get("value");
                if (value != null) {
                    List<Object> names = byName.computeIfAbsent((String) ((Map<String, Object>) p).get("name"), k -> new TreeMap<>())
                            .computeIfAbsent((String) value, k -> new ArrayList<>());
                    if (!names.contains(iflow.get("iflow"))) { // a folder with two models is one iFlow
                        names.add(iflow.get("iflow"));
                    }
                }
            }
        }
        byName.values().removeIf(values -> values.size() < 2);
        for (Object i : iflows) {
            for (Object p : (List<Object>) ((Map<String, Object>) i).get("parameters")) {
                Map<String, Object> param = (Map<String, Object>) p;
                if (param.get("value") != null && byName.containsKey((String) param.get("name"))) {
                    param.put("differs", true);
                }
            }
        }
        List<Object> out = new ArrayList<>();
        byName.forEach((name, values) -> {
            List<Object> list = new ArrayList<>();
            values.forEach((value, names) -> list.add(Json.o().with("value", value).with("iflows", names)));
            out.add(Json.o().with("name", name).with("values", list));
        });
        return out;
    }

    /**
     * {@code iflow.search}: entries whose value contains {@code query} or whose key is {@code query} (both ignoring
     * case), optionally only of one {@code kind} (address, credential, queue, key, file, parameter) or one {@code iflow}.
     */
    public static Map<String, Object> search(Path projectRoot, Map<String, Object> p) throws IOException {
        String query = Json.str(p, "query", "").trim();
        String kind = Json.str(p, "kind", null);
        String only = Json.str(p, "iflow", null);
        if (query.isEmpty() && kind == null) {
            throw new IllegalArgumentException("Give a query, a kind, or both.");
        }
        String q = query.toLowerCase(Locale.ROOT);
        List<Object> hits = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int iflows = 0;
        for (IflowEntries e : read(projectRoot)) {
            if (only != null && !only.equals(e.iflow)) {
                continue;
            }
            iflows++;
            if (e.error != null) {
                warnings.add(e.file + ": " + e.error);
            }
            for (Json.Obj entry : e.entries) {
                String value = String.valueOf(entry.get("value"));
                String key = String.valueOf(entry.get("key"));
                boolean ofKind = kind == null || kind.equals(entry.get("kind"))
                        || ("parameter".equals(kind) && PARAM.matcher(value).find());
                boolean matches = q.isEmpty() || value.toLowerCase(Locale.ROOT).contains(q) || key.equalsIgnoreCase(query);
                if (ofKind && matches) {
                    hits.add(entry);
                }
            }
        }
        Json.Obj result = Json.o().with("query", query).with("kind", kind).with("iflows", iflows).with("hits", hits);
        return warnings.isEmpty() ? result : result.with("warnings", warnings);
    }

    // ------------------------------------------------------------------ headers and properties

    /** Camel Simple references: {@code ${header.x}}, {@code ${headers.x}}, {@code ${in.header.x}}, {@code ${property.x}}, {@code ${exchangeProperty.x}}. */
    private static final Pattern SIMPLE_REF = Pattern.compile("\\$\\{(?:in\\.)?(header|headers|property|exchangeProperty)\\.([^}\\s\\[\\]]+)}");
    /** A script's calls whose name argument is a literal on its own: {@code setHeader("x", …)}, {@code getProperty('x')}; not {@code "x" + y}. */
    private static final Pattern SCRIPT_CALL = Pattern.compile("\\b(set|get)(Header|Property)\\s*\\(\\s*(['\"])([^'\"\\\\$]+)\\3(?=\\s*[,)])");
    /** A script's map reads with a literal name: {@code getHeaders().get("x")}, {@code getProperties().get("x")}. */
    private static final Pattern SCRIPT_MAP_GET = Pattern.compile("\\bget(Headers|Properties)\\s*\\(\\s*\\)\\s*\\.\\s*get\\s*\\(\\s*(['\"])([^'\"\\\\$]+)\\2(?=\\s*\\))");

    /**
     * The headers and properties the iFlow's steps set and read, by name: Content Modifier rows (Create and Delete set,
     * a row of type header or property reads), Camel Simple references in any setting (conditions, expressions,
     * adapter settings, a body), and literal names in its scripts' {@code getHeader}, {@code setHeader},
     * {@code getProperty}, {@code setProperty} and {@code getHeaders().get} calls (and their property forms). Scripts are read as text, not
     * compiled (that could run code): a name built at run time is not found, and a call in a comment is. An
     * XPath's {@code $name} is a read too, where CPI is known to resolve it (F39): Content Modifier XPath rows, Filter
     * and Router XML conditions. A Message Mapping's are read by {@link MappingVariables}. A name read and not set may
     * come from the sender, an adapter, the runtime or a calling iFlow ({@code notSet}). Scripts and mappings that could not be read (in full) go to {@code unread}.
     */
    @SuppressWarnings("unchecked")
    static List<Object> variables(Path projectRoot, IflowEntries e, Properties values, List<Object> unread) {
        Map<String, Json.Obj> byName = new TreeMap<>();
        // Camel compares header names ignoring case (both Groovy engines read X-Id as x-id); properties keep their case.
        java.util.function.BiFunction<String, String, Json.Obj> variable = (kind, name) -> byName.computeIfAbsent(
                kind + "\u0000" + (kind.equals("header") ? name.toLowerCase(Locale.ROOT) : name),
                k -> Json.o().with("name", name).with("kind", kind)
                        .with("sets", new ArrayList<>()).with("reads", new ArrayList<>()));
        List<Object[]> xpaths = new ArrayList<>(); // XPath settings: expression, element, step name, how
        // A Content Modifier's tables and body are read from its step below: only an expression is Camel Simple.
        java.util.Set<Object> modifiers = new java.util.HashSet<>();
        for (Map<String, Object> step : e.steps) {
            if ("contentModifier".equals(step.get("type"))) {
                modifiers.add(step.get("id"));
            }
        }
        for (Json.Obj entry : e.entries) {
            if (modifiers.contains(entry.get("element")) && ("headerTable".equals(entry.get("key"))
                    || "propertyTable".equals(entry.get("key")) || "wrapContent".equals(entry.get("key")))) {
                continue;
            }
            Matcher m = SIMPLE_REF.matcher(resolve(String.valueOf(entry.get("value")), values));
            while (m.find()) {
                use(variable.apply(m.group(1).startsWith("header") ? "header" : "property", m.group(2)), "reads",
                        entry.get("element"), entry.get("node"), entry.get("name"), String.valueOf(entry.get("key")));
            }
        }
        for (Map<String, Object> step : e.steps) {
            Object id = step.get("id");
            Object stepName = step.get("name");
            if ("contentModifier".equals(step.get("type"))) {
                Map<String, Object> config = (Map<String, Object>) step.get("config");
                for (String table : List.of("headers", "properties")) {
                    String kind = table.equals("headers") ? "header" : "property";
                    for (Object o : (List<Object>) config.getOrDefault(table, List.of())) {
                        Map<String, Object> row = (Map<String, Object>) o;
                        String name = String.valueOf(row.getOrDefault("name", "")).trim();
                        String action = String.valueOf(row.getOrDefault("action", "Create"));
                        if (!name.isEmpty()) {
                            // A Delete removes (its name may be a pattern such as Temp*): listed, but it sets nothing.
                            use(variable.apply(kind, name), "sets", id, id, stepName, "Content Modifier: " + action);
                        }
                        String type = String.valueOf(row.getOrDefault("type", "")).toLowerCase(Locale.ROOT);
                        String value = String.valueOf(row.getOrDefault("value", "")).trim();
                        if (action.equalsIgnoreCase("Delete")) {
                            continue; // a Delete removes the name; the row's other cells are not evaluated
                        }
                        if (type.equals("expression")) {
                            Matcher m = SIMPLE_REF.matcher(value);
                            while (m.find()) {
                                use(variable.apply(m.group(1).startsWith("header") ? "header" : "property", m.group(2)), "reads",
                                        id, id, stepName, "Content Modifier: " + name + " from expression");
                            }
                        }
                        if (type.equals("xpath")) {
                            xpaths.add(new Object[] {value, id, stepName, "Content Modifier: " + name + " from XPath"});
                        }
                        if (!value.isEmpty() && (type.equals("header") || type.equals("property") || type.equals("exchangeproperty"))) {
                            use(variable.apply(type.equals("header") ? "header" : "property", value), "reads", id, id, stepName,
                                    "Content Modifier: " + name + " from " + type);
                        }
                    }
                }
                // The body is Camel Simple only as an expression (the default of versions without a type, F38).
                if ("expression".equals(config.get("bodyType"))) {
                    Matcher m = SIMPLE_REF.matcher(String.valueOf(config.getOrDefault("body", "")));
                    while (m.find()) {
                        use(variable.apply(m.group(1).startsWith("header") ? "header" : "property", m.group(2)), "reads",
                                id, id, stepName, "Content Modifier: body");
                    }
                }
            } else if ("filter".equals(step.get("type"))) {
                Map<String, Object> config = (Map<String, Object>) step.get("config");
                xpaths.add(new Object[] {String.valueOf(config.getOrDefault("expression", "")), id, stepName, "Filter"});
            } else if ("router".equals(step.get("type"))) {
                Map<String, Object> config = (Map<String, Object>) step.get("config");
                for (Object o : (List<Object>) config.getOrDefault("routes", List.of())) {
                    Map<String, Object> route = (Map<String, Object>) o;
                    if ("xml".equals(route.get("expressionType"))) {
                        xpaths.add(new Object[] {String.valueOf(route.getOrDefault("condition", "")), id, stepName,
                                "Router: " + route.get("name") + " condition"});
                    }
                }
            } else if ("groovy".equals(step.get("type")) && step.get("file") != null) {
                String file = String.valueOf(step.get("file"));
                String text;
                try {
                    if (!Boolean.TRUE.equals(step.get("fileFound"))) {
                        throw new IOException("not in the project");
                    }
                    text = TextFiles.read(ProjectPaths.checked(projectRoot, projectRoot.resolve(file)));
                } catch (IOException | RuntimeException x) {
                    unread.add(Json.o().with("file", file).with("step", stepName).with("error", x.getMessage()));
                    continue;
                }
                String fileName = file.substring(file.lastIndexOf('/') + 1);
                Matcher call = SCRIPT_CALL.matcher(text);
                while (call.find()) {
                    use(variable.apply(call.group(2).equals("Header") ? "header" : "property", call.group(4)),
                            call.group(1).equals("set") ? "sets" : "reads", id, id, stepName,
                            fileName + ": " + call.group(1) + call.group(2));
                }
                Matcher map = SCRIPT_MAP_GET.matcher(text);
                while (map.find()) {
                    use(variable.apply(map.group(1).equals("Headers") ? "header" : "property", map.group(3)), "reads",
                            id, id, stepName, fileName + ": get" + map.group(1) + "().get");
                }
            } else if ("mmap".equals(step.get("type"))) {
                String file = step.get("file") == null ? "Message Mapping" : String.valueOf(step.get("file"));
                if (!Boolean.TRUE.equals(step.get("fileFound"))) {
                    unread.add(Json.o().with("file", file).with("step", stepName).with("error", "not in the project"));
                    continue;
                }
                MappingVariables.Result mapping = MappingVariables.read(projectRoot, file, (List<Object>) step.get("scripts"));
                for (MappingVariables.Use u : mapping.uses()) {
                    use(variable.apply(u.kind(), u.name()), u.list(), id, id, stepName, u.how());
                }
                for (MappingVariables.Problem x : mapping.problems()) {
                    unread.add(Json.o().with("file", x.file()).with("step", stepName).with("error", x.error()));
                }
            }
        }
        // $name in an XPath: Camel's variable resolver gives the header, else the exchange property (F39). Which one
        // is known only at run time, so it is listed under the kind a step of this iFlow sets, else as a header.
        for (Object[] x : xpaths) {
            for (String name : xpathVariables((String) x[0])) {
                Json.Obj header = byName.get("header\u0000" + name.toLowerCase(Locale.ROOT));
                Json.Obj property = byName.get("property\u0000" + name);
                String kind = !isSet(header) && isSet(property) ? "property" : "header";
                use(variable.apply(kind, name), "reads", x[1], x[1], x[2], x[3] + " ($" + name + ", header else property)");
            }
        }
        List<Object> out = new ArrayList<>();
        for (Json.Obj v : byName.values()) {
            out.add(v.with("notSet", !isSet(v) && !((List<Object>) v.get("reads")).isEmpty()));
        }
        return out;
    }

    /** Whether a step sets the variable; a Delete is listed but sets nothing. */
    @SuppressWarnings("unchecked")
    private static boolean isSet(Json.Obj variable) {
        return variable != null && ((List<Object>) variable.get("sets")).stream()
                .anyMatch(p -> !DELETE.equals(((Map<String, Object>) p).get("how")));
    }

    /** How a Content Modifier's Delete row is listed ({@link #variables}). */
    private static final String DELETE = "Content Modifier: Delete";

    /** A string literal or a comment. */
    private static final Pattern XPATH_TEXT = Pattern.compile("\"[^\"]*\"|'[^']*'|\\(:.*?:\\)", Pattern.DOTALL);
    private static final Pattern XPATH_VAR = Pattern.compile("\\$([A-Za-z_][\\w.-]*+)(?!:)");
    private static final Pattern XPATH_BOUND = Pattern.compile("\\b(?:for|let|some|every)\\s+\\$([A-Za-z_][\\w.-]*)|,\\s*\\$([A-Za-z_][\\w.-]*+)(?:\\s+in\\b|\\s*:=)");

    /**
     * The unprefixed variables an XPath reads, without those it binds itself (for, let, some, every) and without string
     * literals and comments. Read as text: a heuristic, as for the scripts.
     */
    static java.util.Set<String> xpathVariables(String xpath) {
        String code = XPATH_TEXT.matcher(xpath).replaceAll("''");
        java.util.Set<String> bound = new java.util.HashSet<>();
        Matcher b = XPATH_BOUND.matcher(code);
        while (b.find()) {
            bound.add(b.group(1) != null ? b.group(1) : b.group(2));
        }
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        Matcher m = XPATH_VAR.matcher(code);
        while (m.find()) {
            if (!bound.contains(m.group(1))) {
                names.add(m.group(1));
            }
        }
        return names;
    }

    /** A setting with its {@code {{parameters}}} replaced by their values; one without a value stays as written. */
    private static String resolve(String value, Properties values) {
        return PARAM.matcher(value).replaceAll(r -> Matcher.quoteReplacement(values.getProperty(r.group(1).trim(), r.group())));
    }

    /** Adds a place that sets or reads a name, once per element and way. */
    @SuppressWarnings("unchecked")
    private static void use(Json.Obj variable, String list, Object element, Object node, Object name, String how) {
        List<Object> places = (List<Object>) variable.get(list);
        Json.Obj place = Json.o().with("element", element).with("node", node).with("name", name).with("how", how);
        if (!places.contains(place)) {
            places.add(place);
        }
    }

    // ------------------------------------------------------------------ links between iFlows

    /**
     * Collects the iFlow's ProcessDirect addresses and JMS queues, {@code {{parameters}}} resolved from its
     * parameters.prop: a receiver adapter sends there ({@code from}), a sender adapter receives from there ({@code to}).
     */
    private static void endpoints(IflowEntries e, Properties values, Map<String, Json.Obj> links) {
        for (Json.Obj entry : e.entries) {
            String adapter = (String) entry.get("adapter");
            boolean pd = "ProcessDirect".equals(adapter) && "address".equals(entry.get("key"));
            boolean jms = "JMS".equals(adapter) && "queue".equals(entry.get("kind"));
            if (!pd && !jms) {
                continue;
            }
            String written = String.valueOf(entry.get("value"));
            Matcher m = PARAM.matcher(written);
            String resolved = m.replaceAll(r -> Matcher.quoteReplacement(values.getProperty(r.group(1).trim(), r.group())));
            // A parameter without a value, or with an empty one, connects nothing, also as a part of the address
            // (/orders/{{x}} with x empty is not /orders/): each such end stays on its own, as written.
            // A value that is itself a {{parameter}} is not resolved further (one pass, as elsewhere): still open.
            boolean open = resolved.isBlank() || PARAM.matcher(resolved).find() || PARAM.matcher(written).results()
                    .anyMatch(r -> values.getProperty(r.group(1).trim(), "").isBlank());
            String address = open ? written : resolved;
            String key = adapter + "\u0000" + address + (open ? "\u0000" + e.iflow + "\u0000" + entry.get("element") : "");
            Json.Obj link = links.computeIfAbsent(key, k -> Json.o().with("adapter", adapter)
                    .with("address", address).with("from", new ArrayList<>()).with("to", new ArrayList<>()));
            if (open) {
                // A parameter without a value: iFlows that share its name are not shown to be connected.
                link.with("unresolved", true);
            }
            @SuppressWarnings("unchecked")
            List<Object> side = (List<Object>) link.get("receiver".equals(entry.get("direction")) ? "from" : "to");
            Json.Obj end = Json.o().with("iflow", e.iflow).with("element", entry.get("element")).with("node", entry.get("node"))
                    .with("name", entry.get("name"));
            side.add(written.equals(address) ? end : end.with("written", written));
        }
    }

    /**
     * The links, with the matching rule: addresses and queues are compared exactly as written after resolving
     * parameters. An empty side means no imported iFlow is at that end (it may be outside the project);
     * {@code unresolved} marks an address that still holds a parameter without a value.
     */
    private static List<Object> linkList(Map<String, Json.Obj> links) {
        return new ArrayList<>(links.values());
    }

    // ------------------------------------------------------------------ headers and properties across ProcessDirect

    /**
     * For each name an iFlow reads and does not set: the iFlows that call it through ProcessDirect and set that name
     * ({@code callers}), and whether it arrives. SAP documents that a header crosses only when the called iFlow's
     * Allowed Header(s) name it, and an exchange property never does but for SAP_SAPPASSPORT (F70). Direct callers
     * only, whatever the order of the steps; the way back, from the called iFlow to its caller, is not judged (Q-PD1).
     */
    @SuppressWarnings("unchecked")
    private static void fromCallers(List<Object> iflows, Map<String, Json.Obj> links) {
        Map<String, List<Json.Obj>> byName = new LinkedHashMap<>(); // a folder with two models is one iFlow
        for (Object o : iflows) {
            byName.computeIfAbsent((String) ((Json.Obj) o).get("iflow"), k -> new ArrayList<>()).add((Json.Obj) o);
        }
        Map<String, Set<String>> callers = new TreeMap<>(); // called iFlow -> its callers
        for (Json.Obj link : links.values()) {
            if (!"ProcessDirect".equals(link.get("adapter"))) {
                continue;
            }
            for (Object to : (List<Object>) link.get("to")) {
                for (Object from : (List<Object>) link.get("from")) {
                    String called = (String) ((Json.Obj) to).get("iflow");
                    String caller = (String) ((Json.Obj) from).get("iflow");
                    if (!called.equals(caller)) {
                        callers.computeIfAbsent(called, k -> new java.util.TreeSet<>()).add(caller);
                    }
                }
            }
        }
        callers.forEach((called, names) -> {
            for (Json.Obj iflow : byName.get(called)) {
                for (Object o : (List<Object>) iflow.get("variables")) {
                    Json.Obj variable = (Json.Obj) o;
                    if (!Boolean.TRUE.equals(variable.get("notSet"))) {
                        continue;
                    }
                    List<Object> found = new ArrayList<>();
                    for (String name : names) {
                        for (Json.Obj caller : byName.get(name)) {
                            Json.Obj set = sameVariable(variable, (List<Object>) caller.get("variables"));
                            if (set != null) {
                                Crossing c = "header".equals(set.get("kind"))
                                        ? headerCrosses((String) iflow.get("allowedHeaders"), (String) set.get("name"))
                                        : propertyCrosses((String) set.get("name"));
                                found.add(Json.o().with("iflow", name).with("arrives", c.arrives).with("why", c.why)
                                        .with("sets", ((List<Object>) set.get("sets")).stream()
                                                .filter(p -> !DELETE.equals(((Json.Obj) p).get("how"))).toList()));
                            }
                        }
                    }
                    if (!found.isEmpty()) {
                        variable.with("callers", found);
                    }
                }
            }
        });
    }

    /** The variable of the same kind and name that a step sets; header names ignore case, property names do not. */
    private static Json.Obj sameVariable(Json.Obj variable, List<Object> variables) {
        String name = (String) variable.get("name");
        boolean header = "header".equals(variable.get("kind"));
        for (Object o : variables) {
            Json.Obj v = (Json.Obj) o;
            String other = (String) v.get("name");
            if (v.get("kind").equals(variable.get("kind")) && (header ? other.equalsIgnoreCase(name) : other.equals(name)) && isSet(v)) {
                return v;
            }
        }
        return null;
    }

    /** Whether a name reaches the called iFlow: {@code yes}, {@code no} or {@code unknown}, and why. */
    record Crossing(String arrives, String why) {
    }

    private static Crossing propertyCrosses(String name) {
        return "SAP_SAPPASSPORT".equals(name)
                ? new Crossing("yes", "SAP_SAPPASSPORT is the one exchange property that crosses a ProcessDirect call.")
                : new Crossing("no", "An exchange property does not cross a ProcessDirect call: pass the value as a header "
                        + "that this iFlow's Allowed Header(s) name, or in the body.");
    }

    /**
     * Whether the called iFlow's Allowed Header(s) let a header in. SAP documents the setting as a regular expression,
     * names separated by {@code |} without spaces, or a single {@code *} for all headers, and that headers the runtime
     * components use are kept anyway, without naming them (F70). What SAP leaves open is {@code unknown}, not a guess.
     */
    static Crossing headerCrosses(String allowed, String name) {
        boolean runtime = name.regionMatches(true, 0, "SAP", 0, 3) || name.regionMatches(true, 0, "Camel", 0, 5);
        String list = allowed == null ? "" : allowed;
        String shown = list.isBlank() ? "This iFlow has no Allowed Header(s)" : "This iFlow's Allowed Header(s) are " + list;
        if (PARAM.matcher(list).find()) {
            return new Crossing("unknown", shown + ": a parameter in it has no value.");
        }
        if (list.equals("*")) {
            return new Crossing("yes", "This iFlow's Allowed Header(s) are *, which lets every header in.");
        }
        if (!list.isBlank()) {
            try {
                if (Pattern.compile(list).matcher(name).matches()) {
                    return new Crossing("yes", shown + ", which lets this header in.");
                }
                if (Pattern.compile(list, Pattern.CASE_INSENSITIVE).matcher(name).matches()) {
                    return new Crossing("unknown", shown + ", which match " + name + " only when upper and lower case are "
                            + "ignored; SAP's documentation does not say whether they are.");
                }
                if (Pattern.compile(list.trim().replaceAll("\\s*\\|\\s*", "|")).matcher(name).matches()) {
                    return new Crossing("unknown", shown + ", with spaces around a name. SAP asks for names without spaces.");
                }
            } catch (java.util.regex.PatternSyntaxException e) {
                return List.of(list.split("\\|")).contains(name) ? new Crossing("yes", shown + ", which name this header.")
                        : new Crossing("unknown", shown + ", which is not a valid regular expression.");
            }
        }
        if (runtime) {
            return new Crossing("unknown", shown + (list.isBlank() ? "" : ", which do not let this header in")
                    + ". Headers the runtime uses are kept anyway; SAP does not list them.");
        }
        return new Crossing("no", shown + (list.isBlank() ? "" : ", which do not let this header in")
                + ": ProcessDirect passes on only the headers they name.");
    }

    // ------------------------------------------------------------------ reading

    /** An iFlow's index entries, and its steps as {@code iflow.steps} reads them (Content Modifier rows, script files). */
    record IflowEntries(String iflow, String name, String file, String error, List<Json.Obj> entries, Path flowRoot,
                        List<Map<String, Object>> steps, boolean modelRead, String allowedHeaders) {
    }

    @SuppressWarnings("unchecked")
    static List<IflowEntries> read(Path projectRoot) throws IOException {
        Path iflows = projectRoot.resolve("iflows");
        List<ProjectPaths.Entry> files = IflowImport.models(projectRoot);
        // The files the script, mapping and schema steps use, as iflow.steps resolves them (also script collections).
        Map<String, Object> fileOf = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> stepsOf = new LinkedHashMap<>();
        Map<String, String> stepErrors = new LinkedHashMap<>(); // by the model's path: its steps could not be read
        for (Object o : (List<Object>) IflowImport.steps(projectRoot, files).get("steps")) {
            Map<String, Object> s = (Map<String, Object>) o;
            if ("error".equals(s.get("type"))) {
                stepErrors.put(String.valueOf(s.get("iflow")), String.valueOf(s.get("name")));
                continue;
            }
            stepsOf.computeIfAbsent(String.valueOf(s.get("iflow")), k -> new ArrayList<>()).add(s);
            if (s.get("file") != null) {
                fileOf.put(s.get("iflow") + "\u0000" + s.get("id"), s.get("file"));
            }
        }
        List<IflowEntries> out = new ArrayList<>();
        for (ProjectPaths.Entry file : files) {
            String iflow = IflowImport.iflowName(iflows, file.path());
            Path flowRoot = IflowImport.flowRoot(iflows, file.path());
            String path = ProjectPaths.label(projectRoot, file.path());
            List<Json.Obj> entries = new ArrayList<>();
            try {
                file.requireReadable();
                Json.Obj model = IflowModel.read(projectRoot, file.path(), Integer.MAX_VALUE);
                entries(iflow, model, fileOf, entries);
                // Steps that cannot be read would make the headers and properties look complete when they are not.
                out.add(new IflowEntries(iflow, (String) model.get("name"), path, stepErrors.get(path), entries, flowRoot,
                        stepsOf.getOrDefault(iflow, List.of()), true, (String) model.get("allowedHeaders")));
            } catch (Exception ex) {
                out.add(new IflowEntries(iflow, null, path, "Cannot read the iFlow model: " + ex.getMessage(), entries, flowRoot,
                        List.of(), false, null));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void entries(String iflow, Json.Obj model, Map<String, Object> fileOf, List<Json.Obj> out) {
        Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Object o : (List<Object>) model.get("nodes")) {
            Map<String, Object> n = (Map<String, Object>) o;
            nodes.put((String) n.get("id"), n);
        }
        for (Map<String, Object> n : nodes.values()) {
            String id = (String) n.get("id");
            String type = String.valueOf(n.get("kind"));
            String label = n.get("activityType") != null ? (String) n.get("activityType") : type;
            ((Map<String, Object>) n.get("properties")).forEach((k, v) ->
                    add(out, iflow, id, id, (String) n.get("name"), type, label, k, String.valueOf(v), null));
            Object file = fileOf.get(iflow + "\u0000" + id);
            if (file != null) {
                add(out, iflow, id, id, (String) n.get("name"), type, label, "file", (String) file, "file");
            }
        }
        for (Object o : (List<Object>) model.get("flows")) {
            Map<String, Object> f = (Map<String, Object>) o;
            String id = (String) f.get("id");
            if ("message".equals(f.get("kind"))) {
                // An adapter: the diagram shows the system at its outer end (the sender's source, the receiver's target).
                String adapter = String.valueOf(f.get("adapter"));
                boolean receiver = "Receiver".equalsIgnoreCase(String.valueOf(f.get("direction")));
                String system = (String) (receiver ? f.get("target") : f.get("source"));
                String node = nodes.containsKey(system) ? system : (String) (receiver ? f.get("source") : f.get("target"));
                String name = nodes.containsKey(system) ? (String) nodes.get(system).get("name") : (String) f.get("name");
                // Several receivers of one system look alike; the step that calls each tells them apart.
                Map<String, Object> caller = receiver ? nodes.get(String.valueOf(f.get("source"))) : null;
                Object callerName = caller == null ? null : caller.get("name");
                String label = adapter + (receiver ? " receiver" : " sender")
                        + (callerName == null || String.valueOf(callerName).isBlank() ? "" : " from " + callerName);
                ((Map<String, Object>) f.get("properties")).forEach((k, v) -> {
                    Json.Obj entry = add(out, iflow, id, node, name, "adapter", label, k, String.valueOf(v), kindOf(adapter, k));
                    if (entry != null) {
                        entry.with("adapter", adapter).with("direction", receiver ? "receiver" : "sender");
                    }
                });
            } else if (f.get("condition") != null) {
                // A Router's route: the gateway it leaves.
                String gateway = (String) f.get("source");
                String name = (String) f.get("name");
                String shown = name == null || name.isEmpty() ? id : name;
                add(out, iflow, id, gateway, shown, "route", "Route", "condition", (String) f.get("condition"), null);
                ((Map<String, Object>) f.get("properties")).forEach((k, v) ->
                        add(out, iflow, id, gateway, shown, "route", "Route", k, String.valueOf(v), null));
            }
        }
    }

    /** Adds an entry and returns it; null for a key that is skipped or an empty value. */
    private static Json.Obj add(List<Json.Obj> out, String iflow, String element, String node, String name, String type,
                                String label, String key, String value, String kind) {
        if (SKIPPED.contains(key) || value == null || value.isEmpty()) {
            return null;
        }
        Json.Obj entry = Json.o().with("iflow", iflow).with("element", element).with("node", node).with("name", name)
                .with("type", type).with("label", label).with("key", key).with("value", value).with("kind", kind);
        out.add(entry);
        return entry;
    }

    // ------------------------------------------------------------------ parameters

    /** The iFlow's {@code parameters.prop}; empty without one. */
    private static Properties values(Path projectRoot, IflowEntries e) throws IOException {
        Properties values = new Properties();
        Path prop = ProjectPaths.checked(projectRoot, e.flowRoot.resolve("src/main/resources/parameters.prop"));
        if (Files.isRegularFile(prop)) {
            try (InputStream in = Files.newInputStream(prop)) {
                values.load(in);
            }
        }
        return values;
    }

    /**
     * The iFlow's externalized parameters: values from {@code parameters.prop}, type, required flag and description
     * from {@code parameters.propdef} (F69), every {@code {{name}}} use, and which ones are unused (a value nothing
     * uses) or unresolved (used without a value).
     */
    private static List<Object> parameters(Path projectRoot, IflowEntries e, Properties values) throws IOException {
        Path defsPath = ProjectPaths.checked(projectRoot, e.flowRoot.resolve("src/main/resources/parameters.propdef"));
        Map<String, Map<String, String>> defs = definitions(defsPath);
        Map<String, List<Object>> uses = new TreeMap<>();
        for (Json.Obj entry : e.entries) {
            String value = String.valueOf(entry.get("value"));
            // A Content Modifier's table is XML text in the property: a name in it is escaped once more ('Auth' as &apos;Auth&apos;).
            boolean table = value.stripLeading().startsWith("<row");
            Matcher m = PARAM.matcher(value);
            while (m.find()) {
                String name = m.group(1).trim();
                uses.computeIfAbsent(table ? unescapeXml(name) : name, k -> new ArrayList<>()).add(Json.o().with("element", entry.get("element"))
                        .with("node", entry.get("node")).with("name", entry.get("name")).with("key", entry.get("key")));
            }
        }
        for (String name : values.stringPropertyNames()) {
            uses.putIfAbsent(name, new ArrayList<>());
        }
        for (String name : defs.keySet()) {
            uses.putIfAbsent(name, new ArrayList<>());
        }
        List<Object> out = new ArrayList<>();
        uses.forEach((name, u) -> {
            Map<String, String> d = defs.getOrDefault(name, Map.of());
            String description = d.get("description");
            out.add(Json.o().with("name", name).with("value", values.getProperty(name)).with("type", d.get("type"))
                    .with("required", d.containsKey("isRequired") ? "true".equals(d.get("isRequired")) : null)
                    .with("description", description == null || description.isEmpty() ? null : description)
                    .with("uses", u).with("unused", u.isEmpty()).with("unresolved", !u.isEmpty() && values.getProperty(name) == null));
        });
        return out;
    }

    /** The predefined XML entities and character references in text taken from XML that was not parsed. */
    static String unescapeXml(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        Matcher m = Pattern.compile("&(?:(lt|gt|amp|apos|quot)|#(\\d+)|#x([0-9A-Fa-f]+));").matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String r = m.group(1) != null ? switch (m.group(1)) {
                case "lt" -> "<"; case "gt" -> ">"; case "amp" -> "&"; case "apos" -> "'"; default -> "\"";
            } : Character.toString(Integer.parseInt(m.group(2) != null ? m.group(2) : m.group(3), m.group(2) != null ? 10 : 16));
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        return m.appendTail(out).toString();
    }

    /** {@code parameters.propdef}: {@code <parameters><parameter><name/><type/><isRequired/><description/>} (F69). */
    private static Map<String, Map<String, String>> definitions(Path file) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            org.w3c.dom.NodeList params = f.newDocumentBuilder().parse(file.toFile()).getElementsByTagName("parameter");
            for (int i = 0; i < params.getLength(); i++) {
                Map<String, String> d = new LinkedHashMap<>();
                for (org.w3c.dom.Node c = params.item(i).getFirstChild(); c != null; c = c.getNextSibling()) {
                    if (c instanceof org.w3c.dom.Element el) {
                        d.put(el.getTagName(), el.getTextContent().trim());
                    }
                }
                if (d.get("name") != null && !d.get("name").isEmpty()) {
                    out.put(d.get("name"), d);
                }
            }
        } catch (Exception ex) {
            // A definition file that cannot be read leaves values and uses as they are; the rest of the export stays usable.
            return new LinkedHashMap<>();
        }
        return out;
    }
}
