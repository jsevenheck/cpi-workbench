package io.cpiwb.xml;

import io.cpiwb.core.Json;
import io.cpiwb.core.ProjectFiles;
import io.cpiwb.core.RpcHandler;
import io.cpiwb.core.TestRunner;
import io.cpiwb.core.TypedValue;
import io.cpiwb.xml.compat.SaxonCompat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RPC dispatcher of the native XML engine (XSLT, XSD, XPath, project files, test runner). */
public final class XmlEngine implements RpcHandler {

    public static final String VERSION = "0.10.0";

    static {
        io.cpiwb.core.TenantDefaults.apply();
    }

    private final XsltStep xslt = new XsltStep();
    private XsltStep preview;
    private final XsdStep xsd = new XsdStep();
    private final XPathStep xpath = new XPathStep();
    private final SplitStep split = new SplitStep();
    private final FilterStep filter = new FilterStep();
    private final GatherStep gather = new GatherStep();
    private final ConverterStep converter = new ConverterStep();
    private final EncoderStep encoder = new EncoderStep();
    private final DigestStep digest = new DigestStep();
    private final ProjectFiles sessionFiles = new ProjectFiles();

    @Override
    public Map<String, Object> describe() {
        return Json.o()
                .with("name", "cpiwb-xml")
                .with("version", VERSION)
                .with("profile", SaxonCompat.PROFILE)
                .with("profileLabel", SaxonCompat.PROFILE_LABEL)
                .with("saxon", XsltStep.engineVersion())
                .with("java", System.getProperty("java.vm.name") + " " + System.getProperty("java.version"))
                .with("nativeImage", System.getProperty("org.graalvm.nativeimage.imagecode") != null)
                .with("types", TypedValue.TYPES)
                .with("methods", List.of("engine.info", "xslt.run", "xslt.preview", "xsd.validate", "xsd.infer", "xpath.eval", "split.run", "filter.run", "gather.run", "convert.run", "encode.run", "decode.run", "digest.run", "xml.format",
                        "project.open", "project.close", "project.list", "file.read", "file.write", "file.delete", "iflow.import", "iflow.steps", "iflow.models", "iflow.index", "iflow.search", "tests.run"));
    }

    @Override
    public Object call(String method, Map<String, Object> params) throws Exception {
        return call(method, params, sessionFiles);
    }

    @Override
    public Object call(String method, Map<String, Object> params, ProjectFiles files) throws Exception {
        switch (method) {
            case "engine.info":
            case "ping":
                return describe();
            case "xslt.run":
                return xslt.run(withProjectRoot(params, files.root()));
            case "xslt.preview":
                return previewStep().run(withProjectRoot(params, files.root()));
            case "xsd.validate":
                return xsd.run(withProjectRoot(params, files.root()));
            case "xsd.infer":
                return inferXsd(params, files);
            case "xpath.eval":
                return xpath.run(withProjectRoot(params, files.root()));
            case "split.run":
                return split.run(withProjectRoot(params, files.root()));
            case "filter.run":
                return filter.run(withProjectRoot(params, files.root()));
            case "gather.run":
                return gather.run(withProjectRoot(params, files.root()));
            case "convert.run":
                return converter.run(withProjectRoot(params, files.root()));
            case "encode.run":
                return encoder.run(params, false);
            case "decode.run":
                return encoder.run(params, true);
            case "digest.run":
                return digest.run(withProjectRoot(params, files.root()));
            case "xml.format":
                return xpath.format(params);
            case "project.open":
                return files.open(params);
            case "project.close":
                return files.close();
            case "project.list":
                return files.listing();
            case "file.read":
                return files.read(params);
            case "file.write":
                return files.write(params);
            case "file.delete":
                return files.delete(params);
            case "iflow.import":
                return files.iflowImport(params);
            case "iflow.steps":
                return files.iflowSteps();
            case "iflow.models":
                return files.iflowModels();
            case "iflow.index":
                return files.iflowIndex();
            case "iflow.search":
                return files.iflowSearch(params);
            case "tests.run":
                return runTests(params, files);
            default:
                throw new IllegalArgumentException("Unknown method '" + method + "'");
        }
    }

    private static final int MAX_SAMPLES = 500;

    /**
     * {@code {"samples": ["<a/>", …], "paths": ["inputs/order.xml", "inputs/orders", …]}}: bodies and project
     * files; a folder gives its .xml files (not its subfolders). The same text twice is one sample.
     */
    private static Map<String, Object> inferXsd(Map<String, Object> params, ProjectFiles files) throws IOException {
        Map<String, String> samples = new LinkedHashMap<>(); // text -> where it came from
        List<Object> bodies = Json.arr(params, "samples");
        for (int i = 0; bodies != null && i < bodies.size(); i++) {
            samples.putIfAbsent(String.valueOf(bodies.get(i)), bodies.size() == 1 ? "The sample" : "Sample " + (i + 1));
        }
        List<Object> paths = Json.arr(params, "paths");
        List<Path> found = new ArrayList<>();
        for (Object p : paths == null ? List.of() : paths) {
            Path f = files.resolve(String.valueOf(p));
            if (!Files.isDirectory(f)) {
                found.add(f);
                continue;
            }
            int before = found.size();
            try (var list = Files.list(f)) {
                list.filter(x -> Files.isRegularFile(x) && x.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".xml"))
                        .sorted().forEach(found::add);
            }
            if (found.size() == before) {
                throw new IllegalArgumentException("No .xml file in " + p);
            }
        }
        if (samples.size() + found.size() > MAX_SAMPLES) {
            throw new IllegalArgumentException("Too many samples (" + (samples.size() + found.size()) + "); at most " + MAX_SAMPLES + ".");
        }
        for (Path x : found) {
            String rel = files.root().relativize(x).toString().replace('\\', '/');
            samples.putIfAbsent(Json.str(files.read(Json.o().with("path", rel)), "content", ""), rel);
        }
        return new XsdInfer().run(List.copyOf(samples.keySet()), List.copyOf(samples.values()));
    }

    private synchronized XsltStep previewStep() {
        if (preview == null) {
            preview = new XsltStep(true);
        }
        return preview;
    }

    /** Uses the open project as baseDir when the caller did not pass one. */
    private static Map<String, Object> withProjectRoot(Map<String, Object> params, Path root) {
        if (params.get("baseDir") == null && root != null) {
            Map<String, Object> copy = new LinkedHashMap<>(params);
            copy.put("baseDir", root.toString());
            return copy;
        }
        return params;
    }

    private Map<String, Object> runTests(Map<String, Object> params, ProjectFiles files) throws IOException {
        String p = Json.str(params, "path", null);
        Path target = p == null ? files.resolve("tests")
                : (files.root() != null && !Path.of(p).isAbsolute() ? files.resolve(p) : Path.of(p));
        return runTests(target);
    }

    public Map<String, Object> runTests(Path target) throws IOException {
        TestRunner runner = testRunner();
        List<Object> results = new ArrayList<>();
        int passed = 0, failed = 0, skipped = 0;
        for (Path c : TestRunner.findCases(target)) {
            TestRunner.CaseResult r = runner.run(c);
            results.add(r.toJson());
            switch (r.status) {
                case "passed": passed++; break;
                case "skipped": skipped++; break;
                default: failed++;
            }
        }
        return Json.o().with("results", results).with("passed", passed).with("failed", failed).with("skipped", skipped);
    }

    public TestRunner testRunner() {
        return new TestRunner(this, SaxonCompat.PROFILE)
                .register("xslt", (tc, dir, root, params) -> {
                    params.put("xslt", ref(tc.get("xslt"), dir, root));
                    commonParams(tc, dir, root, params);
                    return "xslt.run";
                })
                .register("xsd", (tc, dir, root, params) -> {
                    params.put("schema", ref(tc.get("schema"), dir, root));
                    commonParams(tc, dir, root, params);
                    return "xsd.validate";
                });
    }

    private static void commonParams(Map<String, Object> tc, Path dir, Path root, Map<String, Object> params)
            throws IOException {
        params.put("baseDir", root.toString());
        Map<String, Object> in = Json.obj(tc, "input");
        Map<String, Object> input = new LinkedHashMap<>();
        if (in != null) {
            input.put("body", TestRunner.readText(in.get("body"), dir));
            input.put("headers", in.get("headers"));
            input.put("properties", in.get("properties"));
        }
        params.put("input", input);
        if (tc.get("options") != null) {
            params.put("options", tc.get("options"));
        }
    }

    /** A mapping/schema reference in a case file: path relative to the case dir → project path. */
    private static Map<String, Object> ref(Object value, Path dir, Path root) throws IOException {
        if (value == null) {
            throw new IllegalArgumentException("Case file does not name the mapping/schema");
        }
        Path file = dir.resolve(value.toString()).normalize();
        String rel = root.relativize(file).toString().replace('\\', '/');
        return Json.o().with("path", rel).with("content", io.cpiwb.core.TextFiles.readSource(file));
    }
}
