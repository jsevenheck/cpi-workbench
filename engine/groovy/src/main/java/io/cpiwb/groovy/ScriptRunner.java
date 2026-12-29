package io.cpiwb.groovy;

import com.sap.gateway.ip.core.customdev.util.SoapHeader;
import com.sap.it.api.msglog.MessageLogFactory;
import groovy.lang.Binding;
import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovyCodeSource;
import groovy.lang.GroovySystem;
import groovy.lang.Script;
import io.cpiwb.core.Diagnostic;
import io.cpiwb.core.Json;
import io.cpiwb.core.SimExchange;
import io.cpiwb.core.TextFiles;
import io.cpiwb.core.TypedValue;
import io.cpiwb.groovy.camel.Exchanges;
import org.apache.camel.Exchange;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.MultipleCompilationErrorsException;
import org.codehaus.groovy.control.messages.ExceptionMessage;
import org.codehaus.groovy.control.messages.SyntaxErrorMessage;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.codehaus.groovy.syntax.SyntaxException;

import org.w3c.dom.Element;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLStreamException;
import javax.xml.transform.TransformerFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.Reader;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Simulates the Cloud Integration <em>Groovy Script</em> step: compiles the script with the
 * profile's Groovy version, calls the configured function with a CPI {@code Message} backed by a
 * Camel exchange and reports body, headers, properties, MPL entries, console output and errors.
 * A custom function of a Message Mapping script runs with arguments instead ({@link MappingFunction}).
 */
public final class ScriptRunner {

    /** Script API generation of this engine: "v1" (Groovy 2.4) or "v2" (Groovy 4). */
    private final String apiVersion;
    private final Class<? extends MessageSupport> defaultMessageClass;
    private final Map<String, Class<?>> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Class<?>> eldest) {
            return size() > 32;
        }
    };

    public ScriptRunner(String apiVersion, Class<? extends MessageSupport> defaultMessageClass) {
        this.apiVersion = apiVersion;
        this.defaultMessageClass = defaultMessageClass;
    }

    public synchronized Map<String, Object> run(Map<String, Object> req) throws Exception {
        long t0 = System.nanoTime();
        List<Diagnostic> diags = new ArrayList<>();
        Json.Obj result = Json.o();
        Map<String, Object> scriptRef = Json.obj(req, "script");
        if (scriptRef == null) {
            throw new IllegalArgumentException("Missing 'script'");
        }
        String baseDirStr = Json.str(req, "baseDir", null);
        Path baseDir = baseDirStr == null || baseDirStr.isBlank() ? null : Path.of(baseDirStr).toAbsolutePath().normalize();
        String path = Json.str(scriptRef, "path", "script.groovy");
        String source = scriptRef.get("content") != null ? TextFiles.withoutBom(Json.str(scriptRef, "content", ""))
                : TextFiles.readSource(project(baseDir, path));
        String function = Json.str(req, "function", "processData");
        Map<String, Object> options = Json.obj(req, "options");

        Platform platform = Platform.fromJson(platformData(req, baseDir), baseDir);
        Platform.setCurrent(platform);
        lint(source, apiVersion, diags);

        // ---- compile (cached by source, name and classpath)
        List<String> classpath = new ArrayList<>();
        for (Object o : Json.arr(req, "classpath")) {
            classpath.add(o.toString());
        }
        classpath.addAll(libraryJars(baseDir, path));
        String className = className(path);
        Class<?> scriptClass;
        boolean cached;
        String key = hash(className + "\0" + source + "\0" + jarStamps(baseDir, classpath) + "\0" + baseDir);
        long tc = System.nanoTime();
        scriptClass = cache.get(key);
        cached = scriptClass != null;
        if (scriptClass == null) {
            try {
                scriptClass = compile(source, className, classpath, baseDir);
                cache.put(key, scriptClass);
            } catch (MultipleCompilationErrorsException e) {
                compileDiagnostics(e, apiVersion, diags);
                return finish(result, false, "compile", diags, null, null, platform, "", t0, 0, false, null);
            } catch (CompilationFailedException e) {
                diags.add(Diagnostic.error(e.getMessage()));
                return finish(result, false, "compile", diags, null, null, platform, "", t0, 0, false, null);
            }
        }
        double compileMs = (System.nanoTime() - tc) / 1_000_000.0;

        List<String> mappingFunctions = MappingFunction.list(scriptClass);
        result.with("functions", mappingFunctions);
        MappingFunction mapping = MappingFunction.find(scriptClass, function);
        Method fn = mapping != null ? null : findFunction(scriptClass, function);
        if (fn == null && mapping == null) {
            List<String> steps = stepFunctions(scriptClass);
            diags.add(Diagnostic.error("Function '" + function + "' with one parameter was not found in the script. "
                    + "The Groovy Script step calls " + function + "(message)."
                    + (steps.isEmpty() ? "" : " The script's functions with one parameter: " + String.join(", ", steps) + ".")
                    + (mappingFunctions.isEmpty() ? "" : " The script has Message Mapping functions: "
                    + String.join(", ", mappingFunctions) + ". Enter one of their names as the function to run it.")));
            return finish(result, false, "compile", diags, null, null, platform, "", t0, compileMs, cached, null);
        }
        if (mapping == null && !Json.arr(req, "args").isEmpty()) {
            diags.add(Diagnostic.warning("Arguments are given, but " + function + " is called like a Groovy Script step "
                    + "with the message; only Message Mapping functions take arguments, so they are ignored."));
        }
        if (mapping != null && "v2".equals(apiVersion)) {
            diags.add(Diagnostic.warning("SAP's patch notes (software increment 2602) say that Groovy Script version 2 "
                    + "is not supported in Message Mappings; a tenant ran mapping scripts on Groovy 2.4.21. Run this function on "
                    + "Groovy Script 1.x."));
        }

        // ---- build the message
        SimExchange in = SimExchange.fromJson(Json.obj(req, "input"));
        Exchange exchange = Exchanges.create();
        String bodyType = Json.str(options, "bodyType", "String");
        if ("String".equals(bodyType) && in.bodyText() == null) {
            // Bytes that are no text (an Encoder's GZIP or ZIP result) would be garbled as a String.
            bodyType = "byte[]";
            diags.add(Diagnostic.info("The input body is no text (" + in.getBody().length + " bytes), so the script gets it as byte[]. "
                    + "Which class the body has on a tenant after an Encoder or Decoder is not verified (docs/plan.md Q-E1)."));
        }
        exchange.getIn().setBody(inputBody(in, bodyType));
        exchange.getIn().getHeaders().putAll(in.getHeaders());
        in.getProperties().forEach(exchange::setProperty); // Camel's setProperty: a null value removes the property
        Diagnostic dropped = SimpleStep.nullProperties(in);
        if (dropped != null) {
            diags.add(dropped);
        }
        MessageSupport<?> message = null;
        if (mapping == null) {
            message = newMessage(fn.getParameterTypes()[0], exchange, diags);
            List<Map<String, Object>> answers = new ArrayList<>();
            for (Object o : Json.arr(req, "processDirect")) {
                if (!(o instanceof Map) || !(((Map<?, ?>) o).get("address") instanceof String)) {
                    throw new IllegalArgumentException("processDirect is a list of {address, body} or {address, error}.");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> answer = (Map<String, Object>) o;
                for (String field : answer.keySet()) {
                    if (!List.of("address", "body", "error").contains(field)) {
                        // The published Payload has getContent() only, so a script could not read response headers.
                        throw new IllegalArgumentException("processDirect takes address, body and error, not '" + field + "'.");
                    }
                }
                answers.add(answer);
            }
            message.simulate(iflowId(req, baseDir, path), answers);
            message.setAttachments(attachments(Json.obj(req, "input")));
            message.setSoapHeaders(soapHeaders(Json.obj(req, "input")));
        }
        Json.Obj mappingResult = mapping == null ? null : mapping.describe();
        if (mappingResult != null) {
            result.with("mapping", mappingResult);
        }

        // ---- run
        // The variables a tenant binds (docs/plan.md F49). There is no "out": println goes to System.out, which
        // the run captures for the console. javax.script.filename holding the file name is an assumption.
        Binding binding = new Binding();
        binding.setVariable("javax.script.filename", path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1));
        if ("v1".equals(apiVersion)) {
            binding.setVariable("log", new TenantLogBinding("log", diags));
            binding.setVariable("logger", new TenantLogBinding("logger", diags));
        }
        binding.setVariable("messageLogFactory", new MessageLogFactory());
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        ByteArrayOutputStream sysOut = new ByteArrayOutputStream();
        PrintStream capture = new PrintStream(sysOut, true, StandardCharsets.UTF_8);
        Object returned = null;
        boolean ok = true;
        long tr = System.nanoTime();
        ClassLoader oldCl = Thread.currentThread().getContextClassLoader();
        try {
            System.setOut(capture);
            System.setErr(capture);
            Thread.currentThread().setContextClassLoader(scriptClass.getClassLoader());
            Script script = InvokerHelper.createScript(scriptClass, binding);
            if (mapping != null) {
                mapping.call(script, Json.arr(req, "args"), exchange, diags, mappingResult);
            } else {
                returned = script.invokeMethod(function, new Object[] {message});
            }
        } catch (Throwable e) {
            ok = false;
            diags.add(runtimeDiagnostic(e, className));
            result.with("stackTrace", stackTrace(e, className));
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
            Thread.currentThread().setContextClassLoader(oldCl);
        }
        double runMs = (System.nanoTime() - tr) / 1_000_000.0;
        String consoleText = sysOut.toString(StandardCharsets.UTF_8);
        if (returned != null && !(returned instanceof MessageSupport)) {
            diags.add(Diagnostic.warning("The function returned " + returned.getClass().getName()
                    + " instead of the message; the simulator continues with the message object that was passed in."));
        }
        result.with("runMs", runMs);
        Json.Obj output = ok ? describeOutput(exchange, in.getCharset(), diags) : null;
        Json.Obj changes = null;
        if (ok) {
            changes = Json.o()
                    .with("headers", SimExchange.diff(in.getHeaders(), exchange.getIn().getHeaders()))
                    .with("properties", SimExchange.diff(in.getProperties(), exchange.getProperties()));
        }
        return finish(result, ok, ok ? null : "runtime", diags, output, changes, platform, consoleText, t0,
                compileMs, cached, message);
    }

    /** Input SOAP headers: [{name: "{namespace}local", value: "<header element/>", mustUnderstand, actor}]. */
    @SuppressWarnings("unchecked")
    private static List<SoapHeader> soapHeaders(Map<String, Object> input) {
        List<SoapHeader> out = new ArrayList<>();
        for (Object o : Json.arr(input, "soapHeaders")) {
            if (o instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) o;
                String name = Json.str(m, "name", "header");
                try {
                    out.add(new SoapHeader(QName.valueOf(name), Json.str(m, "value", null),
                            Json.bool(m, "mustUnderstand", false), Json.str(m, "actor", null)));
                } catch (XMLStreamException e) {
                    throw new IllegalArgumentException("Input SOAP header " + name + ": " + e.getMessage(), e);
                }
            }
        }
        return out;
    }

    /** Input attachments: [{name, contentType, text | base64}]. */
    @SuppressWarnings("unchecked")
    private static Map<String, javax.activation.DataHandler> attachments(Map<String, Object> input) {
        Map<String, javax.activation.DataHandler> out = new LinkedHashMap<>();
        for (Object o : Json.arr(input, "attachments")) {
            if (o instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) o;
                if (m.get("file") != null) {
                    // The engine replaces {"file"} by the file's content while a project is open; left here, the
                    // attachment would be empty without a word.
                    throw new IllegalArgumentException("The attachment file " + m.get("file")
                            + " can only be read with a project open: attachment files lie inside the project.");
                }
                String name = Json.str(m, "name", "attachment" + (out.size() + 1));
                String type = Json.str(m, "contentType", "application/octet-stream");
                byte[] data = m.get("base64") != null
                        ? java.util.Base64.getMimeDecoder().decode(Json.str(m, "base64", ""))
                        : Json.str(m, "text", "").getBytes(StandardCharsets.UTF_8);
                out.put(name, new javax.activation.DataHandler(new BytesDataSource(name, type, data)));
            }
        }
        return out;
    }

    /** In-memory attachment content (javax.activation has no byte-array data source of its own). */
    private record BytesDataSource(String name, String contentType, byte[] data) implements javax.activation.DataSource {
        public InputStream getInputStream() { return new ByteArrayInputStream(data); }
        public java.io.OutputStream getOutputStream() throws java.io.IOException {
            throw new java.io.IOException("Read-only attachment");
        }
        public String getContentType() { return contentType; }
        public String getName() { return name; }
    }

    private static String xml(Element element) {
        if (element == null) {
            return null;
        }
        try {
            return io.cpiwb.core.DomXml.serialize(element, TransformerFactory.newInstance());
        } catch (Exception e) {
            return element.toString();
        }
    }

    // ---------------------------------------------------------------- compile

    /**
     * Libraries a script sees besides the runtime: jars in the project's {@code lib/} folder and, for
     * a script of an imported iFlow, the iFlow's own {@code src/main/resources/lib/} (where CPI keeps
     * archives uploaded as iFlow resources).
     */
    static List<String> libraryJars(Path baseDir, String scriptPath) throws java.io.IOException {
        List<String> out = new ArrayList<>();
        if (baseDir == null) {
            return out;
        }
        List<Path> dirs = new ArrayList<>();
        dirs.add(baseDir.resolve("lib"));
        String p = scriptPath.replace('\\', '/');
        if (p.startsWith("iflows/") && p.indexOf('/', 7) > 0) {
            dirs.add(baseDir.resolve(p.substring(0, p.indexOf('/', 7))).resolve("src/main/resources/lib"));
        }
        for (Path dir : dirs) {
            if (Files.isDirectory(dir)) {
                try (java.util.stream.Stream<Path> s = Files.list(dir)) {
                    s.filter(f -> f.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))
                            .sorted()
                            .forEach(f -> out.add(baseDir.relativize(f).toString().replace('\\', '/')));
                }
            }
        }
        return out;
    }

    /** Class path plus modification times, so a replaced jar is picked up. */
    private static String jarStamps(Path baseDir, List<String> classpath) {
        StringBuilder sb = new StringBuilder();
        for (String jar : classpath) {
            sb.append(jar).append('@');
            try {
                sb.append(Files.getLastModifiedTime(project(baseDir, jar)).toMillis());
            } catch (Exception e) {
                sb.append('?');
            }
            sb.append(';');
        }
        return sb.toString();
    }

    private Class<?> compile(String source, String className, List<String> classpath, Path baseDir) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String jar : classpath) {
            urls.add(shadowCopy(project(baseDir, jar)).toUri().toURL());
        }
        ClassLoader parent = getClass().getClassLoader();
        if (!urls.isEmpty()) {
            parent = new URLClassLoader(urls.toArray(new URL[0]), parent);
        }
        CompilerConfiguration cfg = new CompilerConfiguration();
        cfg.setSourceEncoding("UTF-8");
        GroovyClassLoader gcl = new GroovyClassLoader(parent, cfg);
        GroovyCodeSource code = new GroovyCodeSource(source, className + ".groovy", "/groovy/script");
        code.setCachable(false);
        return gcl.parseClass(code);
    }

    /**
     * The class loader reads a copy of each jar, never the project's file: an open jar is locked on
     * Windows, so the user could not replace or delete it while the engine runs. Copies live in one
     * temp folder per engine process (named with its PID); folders of processes that have ended are
     * removed.
     */
    private static Path shadowCopy(Path jar) throws java.io.IOException {
        synchronized (ScriptRunner.class) {
            if (shadowDir == null) {
                Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
                try (java.util.stream.Stream<Path> old = Files.list(tmp)) {
                    old.filter(ScriptRunner::abandoned).forEach(ScriptRunner::deleteQuietly);
                } catch (java.io.IOException ignored) {
                    // best effort
                }
                shadowDir = Files.createTempDirectory(SHADOW_PREFIX + ProcessHandle.current().pid() + "-");
            }
            Files.createDirectories(shadowDir);
        }
        Path copy = shadowDir.resolve(hash(jar + "\0" + Files.getLastModifiedTime(jar).toMillis() + "\0" + Files.size(jar))
                .substring(0, 24) + ".jar");
        if (!Files.exists(copy)) {
            Path part = Files.createTempFile(shadowDir, "copy", ".part");
            Files.copy(jar, part, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.move(part, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return copy;
    }

    private static final String SHADOW_PREFIX = "cpiwb-lib-";
    private static Path shadowDir;

    /** A shadow folder whose engine process is no longer running. */
    private static boolean abandoned(Path dir) {
        String name = dir.getFileName().toString();
        if (!name.startsWith(SHADOW_PREFIX)) {
            return false;
        }
        String[] parts = name.substring(SHADOW_PREFIX.length()).split("-", 2);
        try {
            return ProcessHandle.of(Long.parseLong(parts[0])).map(h -> !h.isAlive()).orElse(true);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Deletes a folder tree; files that are still locked stay. */
    private static void deleteQuietly(Path dir) {
        try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(f -> {
                try {
                    Files.deleteIfExists(f);
                } catch (java.io.IOException ignored) {
                    // in use
                }
            });
        } catch (java.io.IOException ignored) {
            // gone already
        }
    }

    private static Path project(Path baseDir, String relative) {
        if (baseDir == null) {
            throw new IllegalArgumentException("No project folder: cannot read " + relative);
        }
        Path p = baseDir.resolve(relative).normalize();
        if (!p.startsWith(baseDir)) {
            throw new IllegalArgumentException("Path is outside the project: " + relative);
        }
        if (!io.cpiwb.core.ProjectPaths.inside(baseDir, p)) {
            throw new IllegalArgumentException("Path is outside the project: " + relative + " (a symbolic link leads outside)");
        }
        return p;
    }

    static String className(String path) {
        String name = path.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceFirst("\\.(groovy|gsh|gy)$", "");
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            sb.append(Character.isJavaIdentifierPart(c) ? c : '_');
        }
        if (sb.length() == 0 || !Character.isJavaIdentifierStart(sb.charAt(0))) {
            sb.insert(0, "Script_");
        }
        return sb.toString();
    }

    /**
     * A warning when the engine runs on another Java than a tenant's 21 (F48), as a development build does on the
     * system's Java; null on Java 21.
     */
    static Diagnostic javaVersion(int feature) {
        return feature == 21 ? null : Diagnostic.warning("This engine runs on Java " + feature + "; a tenant runs Groovy "
                + "scripts on Java 21 (F48), so behaviour that depends on the JDK (such as XmlUtil.serialize, F25, or date "
                + "and number formats) can differ. Set JAVA_HOME to a Java 21 for a like-for-like run.");
    }

    /** The script's own public instance methods with one parameter: what a Groovy Script step could call. */
    private static List<String> stepFunctions(Class<?> cls) {
        return java.util.Arrays.stream(cls.getDeclaredMethods())
                .filter(m -> m.getParameterCount() == 1 && !m.isSynthetic() && !m.getName().contains("$")
                        && java.lang.reflect.Modifier.isPublic(m.getModifiers())
                        && !java.lang.reflect.Modifier.isStatic(m.getModifiers()))
                .map(Method::getName).distinct().sorted().toList();
    }

    private static Method findFunction(Class<?> cls, String name) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == 1) {
                return m;
            }
        }
        return null;
    }

    private MessageSupport<?> newMessage(Class<?> declared, Exchange exchange, List<Diagnostic> diags) throws Exception {
        Class<? extends MessageSupport> cls = defaultMessageClass;
        if (MessageSupport.class.isAssignableFrom(declared) && declared != MessageSupport.class) {
            cls = declared.asSubclass(MessageSupport.class);
        }
        if ("v2".equals(apiVersion) && cls.getName().equals("com.sap.gateway.ip.core.customdev.util.Message")) {
            diags.add(Diagnostic.warning("Script API v1 Message used in a Groovy Script 2.x profile. Whether CPI's 2.x step "
                    + "still accepts v1 imports is not verified yet (probe fingerprint-v2.groovy)."));
        }
        return cls.getConstructor(Exchange.class).newInstance(exchange);
    }

    private static Object inputBody(SimExchange in, String type) {
        switch (type) {
            case "byte[]":
                return in.getBody();
            case "InputStream":
                // A tenant's HTTPS sender hands on an InputStreamCache (F49): Camel's resettable stream cache.
                return new org.apache.camel.converter.stream.InputStreamCache(in.getBody());
            case "String":
            default:
                return in.getBodyAsString();
        }
    }

    // ---------------------------------------------------------------- output

    static Json.Obj describeOutput(Exchange exchange, Charset charset, List<Diagnostic> diags) {
        Object body = exchange.getIn().getBody();
        // Camel resets a stream cache after each processor (StreamCachingAdvice.after), so the next step reads the
        // body from its start, also when the script read it to the end.
        if (body instanceof org.apache.camel.StreamCache) {
            ((org.apache.camel.StreamCache) body).reset();
        }
        String text;
        String bodyClass = body == null ? "null" : body.getClass().getName();
        try {
            if (body == null) {
                text = "";
            } else if (body instanceof String) {
                text = (String) body;
            } else if (body instanceof byte[]) {
                // Bytes that name their own encoding (an XML declaration) are read in it, else in the input's.
                java.nio.charset.Charset own = io.cpiwb.core.TextFiles.declaredCharset((byte[]) body);
                Charset cs = own == null ? charset : own;
                text = new String((byte[]) body, cs);
                // Bytes that are not decodable or hold a NUL character are no text. Not "the text gives the bytes
                // back": UTF-16 with a little-endian byte order mark is text, and Java encodes it big-endian.
                if (!decodable((byte[]) body, cs) || text.indexOf('\0') >= 0) {
                    diags.add(Diagnostic.warning("UnsupportedInSimulator: the output body is no text (" + ((byte[]) body).length
                            + " bytes). A script's result is shown and passed on as text, which changes such bytes."));
                }
            } else if (body instanceof InputStream || body instanceof Reader) {
                text = exchange.getIn().getBody(String.class);
            } else {
                text = exchange.getIn().getBody(String.class);
                if (text == null) {
                    text = body.toString();
                }
            }
        } catch (RuntimeException e) {
            text = String.valueOf(body);
            diags.add(Diagnostic.warning("Body of type " + bodyClass + " could not be converted to text: " + e.getMessage()));
        }
        Map<String, Object> headers = new LinkedHashMap<>(exchange.getIn().getHeaders());
        Map<String, Object> props = new LinkedHashMap<>(exchange.getProperties());
        return Json.o()
                .with("body", text == null ? "" : text)
                .with("bodyType", bodyClass)
                .with("encoding", charset.name())
                .with("bodySize", text == null ? 0 : text.getBytes(charset).length)
                .with("headers", TypedValue.writeList(headers))
                .with("properties", TypedValue.writeList(props));
    }

    private static boolean decodable(byte[] bytes, Charset cs) {
        try {
            cs.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            return false;
        }
    }

    private Json.Obj finish(Json.Obj result, boolean ok, String failedPhase, List<Diagnostic> diags, Json.Obj output,
                            Json.Obj changes, Platform platform, String console, long t0, double compileMs,
                            boolean cached, MessageSupport<?> message) {
        result.with("ok", ok);
        if (failedPhase != null) {
            result.with("failedPhase", failedPhase);
        }
        platform.notes().forEach(n -> diags.add(Diagnostic.info(n)));
        platform.warnings().forEach(w -> diags.add(Diagnostic.warning(w)));
        if (message != null && message.defaultIflowIdRead()) {
            diags.add(Diagnostic.info("message.exchange.context.name returned '" + MessageSupport.DEFAULT_IFLOW_ID
                    + "': the script is in no iFlow of the project. A tenant returns the iFlow's technical id."));
        }
        // Last, so a compile or runtime error stays the first diagnostic.
        Diagnostic java = javaVersion(Runtime.version().feature());
        if (java != null) {
            diags.add(java);
        }
        List<Object> d = new ArrayList<>();
        diags.forEach(x -> d.add(x.toJson()));
        result.with("diagnostics", d);
        if (output != null) {
            result.with("output", output);
            result.with("changes", changes);
        }
        if (message != null) {
            List<Object> att = new ArrayList<>();
            message.getAttachments().forEach((k, v) -> att.add(Json.o().with("name", k)
                    .with("contentType", v == null ? null : v.getContentType())
                    .with("size", AttachmentHeaders.size(v))));
            result.with("attachments", att);
            List<Object> soap = new ArrayList<>();
            for (SoapHeader h : message.getSoapHeaders()) {
                soap.add(Json.o().with("name", h.getQname() == null ? null : h.getQname().toString())
                        .with("value", xml(h.getElement())).with("mustUnderstand", h.isMustUnderstand())
                        .with("actor", h.getActor()));
            }
            result.with("soapHeaders", soap);
        }
        result.with("mpl", platform.mplJson());
        result.with("apiCalls", platform.apiCallsJson());
        result.with("console", console);
        if (message != null && !message.processDirectCalls().isEmpty()) {
            result.with("processDirectCalls", message.processDirectCalls());
        }
        result.with("timing", Json.o().with("compileMs", compileMs).with("cached", cached)
                .with("totalMs", (System.nanoTime() - t0) / 1_000_000.0));
        result.with("engine", engineInfo());
        return result;
    }

    public Map<String, Object> engineInfo() {
        return Json.o().with("profile", "v1".equals(apiVersion) ? "groovy-1.x" : "groovy-2.x")
                .with("groovy", GroovySystem.getVersion())
                .with("camel", Exchanges.camelVersion())
                .with("java", System.getProperty("java.version"))
                .with("scriptApi", apiVersion);
    }

    // ---------------------------------------------------------------- diagnostics

    private static void compileDiagnostics(MultipleCompilationErrorsException e, String apiVersion, List<Diagnostic> diags) {
        for (Object m : e.getErrorCollector().getErrors()) {
            if (m instanceof SyntaxErrorMessage) {
                SyntaxException se = ((SyntaxErrorMessage) m).getCause();
                diags.add(new Diagnostic(Diagnostic.Severity.ERROR, se.getOriginalMessage() + movedClassHint(se.getOriginalMessage(), apiVersion),
                        null, null, se.getLine(), se.getStartColumn()));
            } else if (m instanceof ExceptionMessage) {
                Exception cause = ((ExceptionMessage) m).getCause();
                diags.add(Diagnostic.error(cause == null ? m.toString() : cause.toString()));
            } else {
                diags.add(Diagnostic.error(String.valueOf(m)));
            }
        }
        if (diags.isEmpty()) {
            diags.add(Diagnostic.error(e.getMessage()));
        }
    }

    private static Diagnostic runtimeDiagnostic(Throwable e, String className) {
        Throwable t = e;
        int line = -1;
        while (t != null && line < 0) {
            line = scriptLine(t, className);
            if (line < 0) {
                t = t.getCause();
            }
        }
        Throwable shown = unwrap(e);
        // An anonymous subclass (e.g. the ScriptLogger's MissingMethodException) shows as the class it stands for.
        Class<?> type = shown.getClass().isAnonymousClass() ? shown.getClass().getSuperclass() : shown.getClass();
        String msg = type.getName() + (shown.getMessage() == null ? "" : ": " + shown.getMessage());
        msg += v1OnlyMethodHint(shown);
        return new Diagnostic(Diagnostic.Severity.ERROR, msg, null, null, line, -1);
    }

    /** Removes Groovy/Java reflection wrappers so the script's own exception is reported. */
    private static Throwable unwrap(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t
                && (t.getClass().getName().equals("org.codehaus.groovy.runtime.InvokerInvocationException")
                    || t instanceof java.lang.reflect.InvocationTargetException)) {
            t = t.getCause();
        }
        return t;
    }

    private static int scriptLine(Throwable t, String className) {
        for (StackTraceElement el : t.getStackTrace()) {
            if ((className + ".groovy").equals(el.getFileName()) && el.getLineNumber() > 0) {
                return el.getLineNumber();
            }
        }
        return -1;
    }

    private static String stackTrace(Throwable e, String className) {
        StringBuilder sb = new StringBuilder();
        Throwable first = unwrap(e);
        for (Throwable t = first; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t != first) {
                sb.append("Caused by: ");
            }
            sb.append(t).append('\n');
            int shown = 0;
            for (StackTraceElement el : t.getStackTrace()) {
                if (el.getClassName().startsWith("io.cpiwb.groovy.ScriptRunner")) {
                    break; // everything below is the simulator itself
                }
                boolean script = (className + ".groovy").equals(el.getFileName());
                boolean internal = el.getClassName().startsWith("org.codehaus.groovy.") || el.getClassName().startsWith("groovy.")
                        || el.getClassName().startsWith("java.lang.reflect.") || el.getClassName().startsWith("jdk.internal.")
                        || el.getClassName().startsWith("io.cpiwb.") || el.getClassName().startsWith("sun.reflect.");
                if (script || (!internal && shown < 6)) {
                    sb.append("    at ").append(el).append('\n');
                    shown++;
                }
            }
        }
        return sb.toString();
    }

    /**
     * XML classes that Groovy 4 (Script 2.x) only has in groovy.xml, no longer in the default-imported groovy.util; a
     * short name only, not the end of a qualified one (that has its own hint). GPathResult is not default-imported
     * (it is in groovy.util.slurpersupport), so without an import neither version compiles it.
     */
    private static final java.util.regex.Pattern MOVED_XML_CLASS =
            java.util.regex.Pattern.compile("(?<![\\w.$])(XmlSlurper|XmlParser|XmlNodePrinter)\\b");

    /** Methods of SAP's v1 Message interface that neither its v2 interface nor a tenant's v2 class has (F49). */
    private static final java.util.regex.Pattern V1_ONLY_METHOD = java.util.regex.Pattern.compile(
            "\\.(getAttachmentWrapperObjects|setAttachmentWrapperObjects)\\s*\\(");

    /**
     * Names Groovy 3 moved out of split packages and Groovy 4 removed under the old name (Groovy 3.0 release notes,
     * "Split package changes"; 4.0, "Legacy package removal"); a 2.x tenant has no groovy.util.XmlSlurper (F50). The
     * slurpersupport classes are those of groovy-all 2.4.21, which groovy-xml 4.0.29 has under groovy.xml.slurpersupport.
     */
    private static final java.util.regex.Pattern MOVED_NAME = java.util.regex.Pattern.compile(
            "\\b(groovy\\.util\\.(?:XmlSlurper|XmlParser|XmlNodePrinter|slurpersupport\\.(?:Attributes?|FilteredAttributes"
            + "|FilteredNodeChildren|GPathResult|NamespaceAwareHashMap|NoChildren|Node|NodeChild|NodeChildren|NodeIterator"
            + "|NodeParents|ReplacementNode|\\*))|groovy\\.xml\\.QName)(?!\\w)");

    /** The name Groovy 4 has for a name {@link #MOVED_NAME} matched. */
    private static String movedTo(String old) {
        if (old.equals("groovy.xml.QName")) {
            return "groovy.namespace.QName";
        }
        return old.startsWith("groovy.util.slurpersupport.") ? "groovy.xml." + old.substring("groovy.util.".length())
                : "groovy.xml." + old.substring(old.lastIndexOf('.') + 1);
    }

    /**
     * The iFlow's technical id for {@code message.exchange.context.name}: as the run names it, else the
     * Bundle-SymbolicName (else the folder's name) of the iFlow under iflows/ that holds the script. A script
     * collection's script runs in
     * another iFlow, so its own name is not used.
     */
    private static String iflowId(Map<String, Object> req, Path baseDir, String path) {
        String given = Json.str(req, "iflowId", null);
        if (given != null && !given.isBlank()) {
            return given;
        }
        String[] parts = path.replace('\\', '/').split("/");
        if (baseDir == null || parts.length < 3 || !"iflows".equals(parts[0])) {
            return null;
        }
        try {
            Path manifest = project(baseDir, "iflows/" + parts[1] + "/META-INF/MANIFEST.MF");
            try (var in = java.nio.file.Files.newInputStream(manifest)) {
                var attributes = new java.util.jar.Manifest(in).getMainAttributes();
                String id = attributes.getValue("Bundle-SymbolicName");
                if ("ScriptCollection".equals(attributes.getValue("SAP-BundleType"))) {
                    return null;
                }
                return id == null ? parts[1] : id.split(";")[0].trim();
            }
        } catch (java.io.IOException | IllegalArgumentException e) {
            return parts[1];
        }
    }

    private static void lint(String source, String apiVersion, List<Diagnostic> diags) {
        // Reported from a tenant (docs/plan.md F73): the editor warns about a JsonSlurper that reads a String.
        if (source.contains("JsonSlurper")) {
            var m = java.util.regex.Pattern
                    .compile("\\.parseText\\s*\\(|\\.parse\\s*\\([^\n]*getBody\\(\\s*(java\\.lang\\.)?String\\b")
                    .matcher(source);
            if (m.find()) {
                diags.add(new Diagnostic(Diagnostic.Severity.INFO, "JsonSlurper reads the body as a String, and the "
                        + "tenant's editor warns about that. Read it as a stream: new JsonSlurper().parse("
                        + "message.getBody(java.io.Reader)).", "lint", null, lineOf(source, m.start()), 1));
            }
        }
        // Read without strings and comments (a GString's ${...} code stays): a class name in a string is text, not a use,
        // and an import in a comment imports nothing.
        String code = blankStringsAndComments(source);
        String[] lines = code.split("\n", -1);
        java.util.Set<String> movedReported = new java.util.HashSet<>();
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.startsWith("import ") && l.replace(";", "").endsWith(".*")) {
                diags.add(new Diagnostic(Diagnostic.Severity.INFO, "Wildcard import: SAP recommends explicit imports "
                        + "for Groovy Script 2.x compatibility.", "lint", null, i + 1, 1));
            }
            if (l.startsWith("//") || l.startsWith("*")) {
                continue;
            }
            // An old name, imported or written in full: Groovy 2.4 has only it, Groovy 4 only the new one.
            java.util.regex.Matcher old = MOVED_NAME.matcher(l);
            while ("v1".equals(apiVersion) && old.find()) {
                if (movedReported.add(old.group(1))) {
                    diags.add(new Diagnostic(Diagnostic.Severity.INFO, old.group(1) + " is gone in Groovy Script 2.x "
                            + "(Groovy 4), which has it as " + movedTo(old.group(1)) + ". Groovy 2.4 of 1.x has only the old "
                            + "name, so change it when you upgrade the step.", "lint", null, i + 1, 1));
                }
            }
            if (l.startsWith("import ")) {
                continue;
            }
            java.util.regex.Matcher m = MOVED_XML_CLASS.matcher(l);
            while ("v1".equals(apiVersion) && m.find()) {
                String cls = m.group(1);
                if (!imported(code, cls) && movedReported.add(cls)) {
                    diags.add(new Diagnostic(Diagnostic.Severity.INFO, cls + " is groovy.util." + cls + " here, a default "
                            + "import of Groovy 2.4. Groovy Script 2.x (Groovy 4) has it only in groovy.xml: when you upgrade "
                            + "the step, add 'import groovy.xml." + cls + "' (Groovy 2.4 of 1.x does not have that name).",
                            "lint", null, i + 1, 1));
                }
            }
            java.util.regex.Matcher v = V1_ONLY_METHOD.matcher(l);
            if ("v2".equals(apiVersion) && v.find()) {
                diags.add(new Diagnostic(Diagnostic.Severity.WARNING, v.group(1) + "() is part of the Script API v1 "
                        + "Message but not of the v2 Message (SAP's interface script.v2.api 4.2.2 and a tenant's class).",
                        "lint", null, i + 1, 1));
            }
        }
        if ("v1".equals(apiVersion)) {
            for (int line : defaultBeforeCase(source)) {
                diags.add(new Diagnostic(Diagnostic.Severity.INFO, "A switch's default is not its last branch. Groovy "
                        + "Script 2.x (Groovy 3 and later) refuses that: \"a default branch must only appear as the last branch "
                        + "of a switch\". Move default to the end when you upgrade the step.", "lint", null, line, 1));
            }
        }
        upgradeReadiness(source, code, diags);
    }

    // ---- SAP's "Ensure Upgrade Readiness" guidelines for scripts (F71), which its script editor checks on 1.x and 2.x

    /** The class groups SAP's guidelines name as unsupported; "org.apache.camel" only in part, so it has its own hint. */
    private static final java.util.regex.Pattern UNSUPPORTED_CLASS = java.util.regex.Pattern.compile(
            "(?<![\\w.$])(org\\.osgi\\.framework|org\\.osgi\\.service\\.event|org\\.quartz|org\\.springframework|com\\.zaxxer\\.hikari"
            + "|groovy\\.sql|net\\.sf\\.saxon|org\\.bouncycastle|org\\.opensaml\\.xmlsec\\.signature|org\\.jasypt|iaik|org\\.apache\\.sshd"
            + "|com\\.jcraft\\.jsch|org\\.apache\\.camel)\\.\\w");
    /** Calls the guidelines name: they reach the runtime the script shares with other iFlows. */
    private static final java.util.regex.Pattern SYSTEM_CALL = java.util.regex.Pattern.compile(
            "(?<![\\w$])(System\\s*\\.\\s*(?:exit|getenv|getProperty)|TimeZone\\s*\\.\\s*setDefault)\\s*\\(");
    /** System.out / System.err output, and Groovy's own print, println; not another object's, nor one the script declares. */
    private static final java.util.regex.Pattern PRINT_CALL = java.util.regex.Pattern.compile(
            "(?<![\\w$])System\\s*\\.\\s*(?:out|err)\\s*\\.\\s*print(?:ln|f)?\\b"
            + "|(?<![\\w.$&])(?<!\\b(?:def|void)\\s)print(?:ln|f)?\\b(?!\\s*(?:[=:.,)\\]}]|\\*?\\.))");
    private static final java.util.regex.Pattern IMPORT = java.util.regex.Pattern.compile(
            "(?m)(?:^|;)[ \\t]*import[ \\t]+(static[ \\t]+)?([\\w$]+(?:\\.[\\w$]+)*)(\\.\\*)?(?:[ \\t]+as[ \\t]+([\\w$]+))?[ \\t]*(?=;|\\r?$)");

    /**
     * What SAP's guidelines ask of a script on either version, as far as its documentation says it: the full class list
     * is in SAP Note 3645155, which is not public. Hints about the text, one per class group or call; the run is not
     * affected. {@code code} is the source without strings and comments.
     */
    private static void upgradeReadiness(String source, String code, List<Diagnostic> diags) {
        String guideline = "SAP's upgrade readiness guidelines";
        java.util.Set<String> reported = new java.util.HashSet<>();
        java.util.regex.Matcher m = UNSUPPORTED_CLASS.matcher(code);
        while (m.find()) {
            String group = m.group(1);
            if (!reported.add(group)) {
                continue;
            }
            int line = lineOf(code, m.start(1));
            diags.add(group.equals("org.apache.camel")
                    ? new Diagnostic(Diagnostic.Severity.INFO, "org.apache.camel: " + guideline + " do not support some internal "
                            + "Camel classes. Which ones is only in SAP Note 3645155, so check this one there or use SAP's script "
                            + "API instead.", "lint", null, line, 1)
                    : new Diagnostic(Diagnostic.Severity.WARNING, group + ": " + guideline + " name these classes as unsupported "
                            + "in scripts (1.x and 2.x). A script that uses them can fail after an update of the tenant. SAP Note "
                            + "3645155 lists alternatives.", "lint", null, line, 1));
        }
        m = SYSTEM_CALL.matcher(code);
        while (m.find()) {
            String call = m.group(1).replaceAll("\\s+", "");
            if (reported.add(call)) {
                diags.add(new Diagnostic(Diagnostic.Severity.WARNING, call + "(): " + guideline + " do not support it. "
                        + (call.equals("System.exit") || call.equals("TimeZone.setDefault")
                        ? "It affects the whole runtime, not only this script."
                        : "Pass such values in as an externalized parameter, a header or a property."),
                        "lint", null, lineOf(code, m.start(1)), 1));
            }
        }
        m = PRINT_CALL.matcher(code);
        if (m.find()) {
            diags.add(new Diagnostic(Diagnostic.Severity.INFO, m.group().replaceAll("\\s+", "") + ": " + guideline + " ask to leave "
                    + "console output out of a script. To log on the tenant, use messageLogFactory.", "lint", null,
                    lineOf(code, m.start()), 1));
        }
        // The path is in a string, so only comments are blanked here.
        String withStrings = blankComments(source);
        // Only a path that starts there: a longer file system path names something else.
        java.util.regex.Matcher resource = RESOURCE_PATH.matcher(withStrings);
        if (resource.find()) {
            int path = resource.start(1);
            diags.add(new Diagnostic(Diagnostic.Severity.INFO, "src/main/resources: " + guideline + " ask to name a resource by its "
                    + "path below that folder, /xsd/customer.xsd instead of src/main/resources/xsd/customer.xsd.", "lint", null,
                    lineOf(withStrings, path), 1));
        }
        unusedImports(source, code, diags);
    }

    /** One hint for all imports the script does not use or repeats: SAP's own templates bring one (java.util.HashMap). */
    private static void unusedImports(String source, String code, List<Diagnostic> diags) {
        StringBuilder rest = new StringBuilder(code);
        List<Object[]> imports = new ArrayList<>(); // text, simple name, line
        java.util.regex.Matcher m = IMPORT.matcher(code);
        while (m.find()) {
            blank(rest, m.start(), m.end());
            if (m.group(3) == null) { // what a wildcard brings in is not known from the text; it has its own hint
                String name = m.group(2);
                imports.add(new Object[] {(m.group(1) == null ? "" : "static ") + name + (m.group(4) == null ? "" : " as " + m.group(4)),
                        m.group(4) != null ? m.group(4) : name.substring(name.lastIndexOf('.') + 1), lineOf(code, m.start(2))});
            }
        }
        List<String> unused = new ArrayList<>();
        int first = 0;
        java.util.Set<Object> seen = new java.util.HashSet<>();
        for (Object[] i : imports) {
            String name = java.util.regex.Pattern.quote((String) i[1]);
            boolean repeated = !seen.add(i[0]);
            // "$NAME" in a GString reads it too; strings are blanked in the code, so the source is asked.
            boolean used = java.util.regex.Pattern.compile("(?<![\\w$])" + name + "(?![\\w$])").matcher(rest).find()
                    || java.util.regex.Pattern.compile("\\$" + name + "(?![\\w$])").matcher(source).find()
                    // A static import of a getter or setter is used as a property.
                    || ((String) i[0]).startsWith("static ") && ((String) i[1]).matches("(get|set|is)[A-Z].*");
            if (repeated || !used) {
                unused.add(i[0] + " (line " + i[2] + (repeated ? ", repeated)" : ")"));
                first = first == 0 ? (int) i[2] : first;
            }
        }
        if (!unused.isEmpty()) {
            diags.add(new Diagnostic(Diagnostic.Severity.INFO, "Unused import" + (unused.size() == 1 ? "" : "s") + ": "
                    + String.join(", ", unused) + ". SAP's upgrade readiness guidelines ask to remove them: an import of a class "
                    + "that a later runtime no longer has fails the script even if nothing uses it.", "lint", null, first, 1));
        }
    }

    /**
     * Whether an import names the class (any package: the old name has its own hint) or a package that holds it with a
     * wildcard (a wildcard covers no subpackage); without one, an XML class of Groovy 2.4 resolves through the default
     * import of groovy.util.
     */
    private static boolean imported(String source, String cls) {
        String pkg = "GPathResult".equals(cls) ? "slurpersupport" : "xml";
        return java.util.regex.Pattern.compile("(?m)^\\s*import\\s+[\\w.]+\\.(" + cls + "|" + "\\*)\\s*;?\\s*$").matcher(source).results()
                .anyMatch(r -> !r.group(1).equals("*") || r.group().contains("." + pkg + ".*"));
    }

    private static final java.util.regex.Pattern RESOURCE_PATH =
            java.util.regex.Pattern.compile("[\"']/?(src/main/resources)");

    private static final java.util.regex.Pattern SWITCH = java.util.regex.Pattern.compile("\\bswitch\\s*\\(");
    private static final java.util.regex.Pattern BRANCH = java.util.regex.Pattern.compile("\\b(default\\s*:|case\\b)");

    /**
     * The lines of a switch's {@code default} that a {@code case} of the same switch follows. Read from the text
     * with strings and comments blanked (a heuristic, nothing is compiled); branches of nested brackets are not the switch's.
     */
    static List<Integer> defaultBeforeCase(String source) {
        String code = blankStringsAndComments(source);
        List<Integer> out = new ArrayList<>();
        java.util.regex.Matcher sw = SWITCH.matcher(code);
        while (sw.find()) {
            int open = code.indexOf('{', closing(code, sw.end() - 1));
            if (open < 0) {
                continue;
            }
            int end = closing(code, open);
            int defaultAt = -1;
            int depth = 0;
            for (int i = open + 1; i < end; i++) {
                char c = code.charAt(i);
                if (c == '{' || c == '(' || c == '[') {
                    depth++;
                } else if (c == '}' || c == ')' || c == ']') {
                    depth--;
                } else if (depth == 0 && Character.isLetter(c) && (i == 0 || !Character.isJavaIdentifierPart(code.charAt(i - 1)))) {
                    java.util.regex.Matcher b = BRANCH.matcher(code).region(i, end);
                    if (b.lookingAt()) {
                        if (b.group(1).startsWith("default")) {
                            defaultAt = i;
                        } else if (defaultAt >= 0) {
                            out.add(lineOf(code, defaultAt));
                            break;
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The index of the bracket that closes the one at {@code open}, or the text's end. */
    private static int closing(String code, int open) {
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{' || c == '(' || c == '[') {
                depth++;
            } else if ((c == '}' || c == ')' || c == ']') && --depth == 0) {
                return i;
            }
        }
        return code.length();
    }

    private static int lineOf(String text, int index) {
        int line = 1;
        for (int i = 0; i < index; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * The source with the contents of comments and of quoted strings (single, double, triple) replaced by spaces,
     * line breaks kept. Slashy strings are left as they are, so a quote or // in one starts nothing.
     */
    static String blankStringsAndComments(String s) {
        return blanked(s, true);
    }

    /** The source with only its comments blanked. */
    static String blankComments(String s) {
        return blanked(s, false);
    }

    private static String blanked(String s, boolean strings) {
        StringBuilder out = new StringBuilder(s);
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("//", i)) {
                int e = s.indexOf('\n', i);
                i = blank(out, i, e < 0 ? s.length() : e);
            } else if (s.startsWith("/*", i)) {
                int e = s.indexOf("*/", i + 2);
                i = blank(out, i, e < 0 ? s.length() : e + 2);
            } else if (s.startsWith("\"\"\"", i) || s.startsWith("'''", i)) {
                int e = s.indexOf(s.substring(i, i + 3), i + 3);
                int end = e < 0 ? s.length() : e + 3;
                if (strings) {
                    blank(out, i, end);
                    if (s.charAt(i) == '"') {
                        keepInterpolation(s, out, i, end);
                    }
                }
                i = end;
            } else if (s.charAt(i) == '"' || s.charAt(i) == '\'') {
                char q = s.charAt(i);
                int e = i + 1;
                while (e < s.length() && s.charAt(e) != q && s.charAt(e) != '\n') {
                    e += s.charAt(e) == '\\' ? 2 : 1;
                }
                int end = Math.min(e + 1, s.length());
                if (strings) {
                    blank(out, i, end);
                    if (q == '"') {
                        keepInterpolation(s, out, i, end);
                    }
                }
                i = end;
            } else if (s.charAt(i) == '/') {
                i = slashyEnd(s, i);
            } else {
                i++;
            }
        }
        return out.toString();
    }

    /** After what a slash can only start a slashy string, not divide: an operator, an opening bracket, a keyword, a line's start. */
    private static final java.util.regex.Pattern BEFORE_SLASHY =
            java.util.regex.Pattern.compile("(?:^|[=(,\\[{:;!&|?~<>+\\n]|\\b(?:return|case|in|assert))[ \\t]*$");

    /** The end of the slashy string that starts at {@code i}, on one line; the next character for a division. */
    private static int slashyEnd(String s, int i) {
        if (!BEFORE_SLASHY.matcher(s.substring(Math.max(0, i - 40), i)).find()) {
            return i + 1;
        }
        for (int e = i + 1; e < s.length() && s.charAt(e) != '\n'; e++) {
            if (s.charAt(e) == '\\') {
                e++;
            } else if (s.charAt(e) == '/') {
                return e + 1;
            }
        }
        return i + 1;
    }

    /**
     * Puts back the code of a GString's {@code ${...}} parts, which runs like any other code, with the strings and
     * comments inside them blanked; the braces are counted (a heuristic: a brace in such an inner string counts too).
     */
    private static void keepInterpolation(String s, StringBuilder out, int from, int to) {
        for (int i = s.indexOf("${", from); i >= 0 && i < to; i = s.indexOf("${", i + 1)) {
            if (i > 0 && s.charAt(i - 1) == '\\') {
                continue;
            }
            int depth = 0;
            int j = i + 1;
            for (; j < to; j++) {
                char c = s.charAt(j);
                if (c == '{') {
                    depth++;
                } else if (c == '}' && --depth == 0) {
                    break;
                }
            }
            // The part's code, with its own strings and comments blanked in turn.
            String inner = blankStringsAndComments(s.substring(i + 2, Math.min(j, to)));
            for (int k = 0; k < inner.length(); k++) {
                out.setCharAt(i + 2 + k, inner.charAt(k));
            }
        }
    }

    private static int blank(StringBuilder out, int from, int to) {
        for (int i = from; i < to; i++) {
            if (out.charAt(i) != '\n') {
                out.setCharAt(i, ' ');
            }
        }
        return to;
    }

    private static String movedClassHint(String message, String apiVersion) {
        String msg = message == null ? "" : message;
        if ("v1".equals(apiVersion) && msg.contains("unable to resolve class com.sap.it.script.v2.")) {
            return " (Script API v2 needs a Groovy Script 2.x step; this runtime is Groovy Script 1.x)";
        }
        if ("v1".equals(apiVersion) && java.util.regex.Pattern.compile("unable to resolve class groovy\\.xml\\.(slurpersupport\\.)?"
                + "(XmlSlurper|XmlParser|XmlNodePrinter|GPathResult)\\b").matcher(msg).find()) {
            return " (Groovy 2.4 has it in groovy.util; groovy.xml has it from Groovy 3 on, so in Groovy Script 2.x)";
        }
        java.util.regex.Matcher old = java.util.regex.Pattern.compile("unable to resolve class " + MOVED_NAME.pattern()).matcher(msg);
        if (!"v1".equals(apiVersion) && old.find()) {
            return " (Groovy 4 has it as " + movedTo(old.group(1)) + ")";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("unable to resolve class (XmlSlurper|XmlParser|XmlNodePrinter|GPathResult)\\b")
                .matcher(msg);
        if (!m.find()) {
            return "";
        }
        if ("v1".equals(apiVersion)) {
            // Groovy 2.4 imports groovy.util by default, not groovy.util.slurpersupport.
            return "GPathResult".equals(m.group(1)) ? " (Groovy 2.4 has it as groovy.util.slurpersupport.GPathResult: add "
                    + "'import groovy.util.slurpersupport.GPathResult'; in Groovy Script 2.x it is groovy.xml.slurpersupport.GPathResult)" : "";
        }
        String pkg = "GPathResult".equals(m.group(1)) ? "groovy.xml.slurpersupport." : "groovy.xml.";
        return " (Groovy 4 moved it out of groovy.util: add 'import " + pkg + m.group(1) + "')";
    }

    private static String v1OnlyMethodHint(Throwable t) {
        String msg = t.getMessage();
        if (t instanceof groovy.lang.MissingMethodException && msg != null
                && msg.contains("com.sap.it.script.v2.api.Message") && V1_ONLY_METHOD.matcher("." + ((groovy.lang.MissingMethodException) t).getMethod() + "(").find()) {
            return " (this method is part of the Script API v1 Message only)";
        }
        return "";
    }

    // ---------------------------------------------------------------- platform data

    /** Platform data from the project's platform/ folder; keys given in the request replace the folder's. */
    private static Map<String, Object> platformData(Map<String, Object> req, Path baseDir) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        if (baseDir != null) {
            for (String[] f : PLATFORM_FILES) {
                Path file = baseDir.resolve("platform").resolve(f[1]);
                if (Files.isRegularFile(file)) {
                    try {
                        out.put(f[0], Json.parse(TextFiles.readSource(file)));
                    } catch (RuntimeException e) {
                        throw new IllegalArgumentException("platform/" + f[1] + ": " + e.getMessage(), e);
                    }
                }
            }
        }
        Map<String, Object> p = Json.obj(req, "platform");
        if (p != null) {
            out.putAll(p);
        }
        return out;
    }

    private static final String[][] PLATFORM_FILES = {
            {"credentials", "credentials.json"},
            {"valueMappings", "value-mappings.json"},
            {"partnerDirectory", "partner-directory.json"},
            {"keystore", "keystore.json"},
            {"numberRanges", "number-ranges.json"},
    };

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
