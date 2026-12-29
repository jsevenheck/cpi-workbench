package io.cpiwb.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoreTest {

    @Test
    void jsonRoundTrip() {
        String text = "{\"a\":1,\"b\":[true,false,null],\"c\":\"x\\n\\\"y\\\" \\u00e4\",\"d\":1.5,\"e\":{}}";
        Object parsed = Json.parse(text);
        assertEquals(text.replace("\\u00e4", "ä"), Json.write(parsed));
        Map<String, Object> m = Json.parseObject(text);
        assertEquals(1L, m.get("a"));
        assertEquals(new BigDecimal("1.5"), m.get("d"));
    }

    @Test
    void jsonRejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":1"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1,]x"));
    }

    @Test
    void wholeNumbersAreReadExactlyOrRejected() {
        Map<String, Object> m = Json.parse("{\"a\":9007199254740993.0,\"b\":9.007199254740993e15,\"c\":\"9007199254740993\","
                + "\"d\":5e3,\"e\":99999999999999999999,\"f\":1.5,\"g\":\"x\",\"h\":9223372036854775807}") instanceof Map<?, ?> x
                ? cast(x) : null;
        assertEquals(9007199254740993L, Json.num(m, "a", 0));
        assertEquals(9007199254740993L, Json.num(m, "b", 0));
        assertEquals(9007199254740993L, Json.num(m, "c", 0));
        assertEquals(5000L, Json.num(m, "d", 0));
        assertEquals(Long.MAX_VALUE, Json.num(m, "h", 0));
        assertEquals(7L, Json.num(m, "missing", 7));
        // longValue() wrapped e and cut f without a word.
        for (String k : List.of("e", "f", "g")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Json.num(m, k, 0));
            assertTrue(e.getMessage().startsWith(k + " must be a whole number"), e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    @Test
    void typedValues() {
        assertEquals(42, TypedValue.toJava("Integer", "42"));
        assertEquals(42L, TypedValue.toJava("Long", " 42 "));
        assertEquals(Boolean.TRUE, TypedValue.toJava("Boolean", "true"));
        assertNull(TypedValue.toJava("null", "whatever"));
        assertEquals("Integer", TypedValue.typeOf(7));
        assertEquals("byte[]", TypedValue.typeOf(new byte[] {1}));
        assertThrows(IllegalArgumentException.class, () -> TypedValue.toJava("Integer", "abc"));
        assertThrows(IllegalArgumentException.class, () -> TypedValue.toJava("Foo", "1"));
    }

    @Test
    void readMapAcceptsListAndShorthand() {
        Map<String, Object> list = TypedValue.readMap(List.of(
                Map.of("name", "a", "value", "1", "type", "Integer"),
                Map.of("name", "b", "value", "x", "disabled", true)));
        assertEquals(Map.of("a", 1), list);
        Map<String, Object> shorthand = TypedValue.readMap(Map.of("x", "1", "y", Map.of("value", "2", "type", "Long")));
        assertEquals("1", shorthand.get("x"));
        assertEquals(2L, shorthand.get("y"));
    }

    @Test
    void diffDetectsTypeChanges() {
        Map<String, Object> d = SimExchange.diff(Map.of("a", "1", "b", "x"), Map.of("a", 1, "c", "y"));
        assertEquals(List.of("c"), d.get("added"));
        assertEquals(List.of("a"), d.get("changed"));
        assertEquals(List.of("b"), d.get("removed"));
    }

    @Test
    void xmlCompareIgnoresFormatting() {
        assertNull(TestRunner.compare("<a>\n  <b x=\"1\">t</b>\n</a>", "<a><b x=\"1\">t</b></a>", "xml"));
        String diff = TestRunner.compare("<a><b>t</b></a>", "<a><b>u</b></a>", "xml");
        assertTrue(diff.contains("expected text 't'"), diff);
        assertTrue(TestRunner.compare("x", "y", "text").startsWith("line 1"));
    }

    @Test
    void corsAcceptsOnlyExactLocalOrigins() {
        for (String ok : List.of("http://localhost:5173", "http://127.0.0.1:7777", "tauri://localhost", "http://tauri.localhost",
                "https://tauri.localhost")) {
            assertTrue(RpcServer.isLocalOrigin(ok), ok);
        }
        for (String bad : List.of("http://tauri.localhost.example.invalid", "http://localhost.example.invalid:80",
                "http://127.0.0.1.example.invalid:80", "tauri://localhost.evil", "http://localhost", "https://example.com",
                "http://user@localhost:5173", "null", "file://localhost")) {
            assertFalse(RpcServer.isLocalOrigin(bad), bad);
        }
    }

    @Test
    void closedProjectRefusesFileAccess(@TempDir Path tmp) throws Exception {
        ProjectFiles files = new ProjectFiles();
        files.open(Map.of("dir", tmp.toString()));
        Files.writeString(tmp.resolve("a.txt"), "x");
        assertEquals("x", files.read(Map.of("path", "a.txt")).get("content"));
        files.close();
        assertNull(files.root());
        assertThrows(IllegalStateException.class, () -> files.read(Map.of("path", "a.txt")));
    }

    /** createNew is checked by the file system: a file another process wrote after the caller looked stays. */
    @Test
    void createNewDoesNotReplaceAFile(@TempDir Path tmp) throws Exception {
        ProjectFiles files = new ProjectFiles();
        files.open(Map.of("dir", tmp.toString()));
        files.write(Map.of("path", "sub/a.txt", "content", "first", "createNew", true));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> files.write(Map.of("path", "sub/a.txt", "content", "second", "createNew", true)));
        assertEquals("exists already: sub/a.txt", e.getMessage());
        assertEquals("first", Files.readString(tmp.resolve("sub/a.txt")));
        files.write(Map.of("path", "sub/a.txt", "content", "third"));
        assertEquals("third", Files.readString(tmp.resolve("sub/a.txt")));
    }

    /** Paths are checked where they really lead: a symbolic link inside the project may not point outside. */
    @Test
    void symbolicLinksStayInsideTheProject(@TempDir Path tmp) throws Exception {
        Path project = Files.createDirectories(tmp.resolve("project"));
        Files.writeString(tmp.resolve("outside.txt"), "secret");
        Files.createDirectories(tmp.resolve("outdir"));
        Files.writeString(project.resolve("inside.txt"), "inside");
        try {
            Files.createSymbolicLink(project.resolve("out.txt"), tmp.resolve("outside.txt"));
            Files.createSymbolicLink(project.resolve("outdir"), tmp.resolve("outdir"));
            Files.createSymbolicLink(project.resolve("in.txt"), project.resolve("inside.txt"));
            Files.createSymbolicLink(project.resolve("dangling.txt"), tmp.resolve("not-yet.txt"));
        } catch (UnsupportedOperationException | java.io.IOException e) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links are not available here: " + e);
        }
        ProjectFiles files = new ProjectFiles();
        files.open(Map.of("dir", project.toString()));
        assertThrows(IllegalArgumentException.class, () -> files.read(Map.of("path", "out.txt")));
        assertThrows(IllegalArgumentException.class, () -> files.write(Map.of("path", "outdir/new.txt", "content", "x")));
        assertThrows(IllegalArgumentException.class, () -> files.write(Map.of("path", "dangling.txt", "content", "x")));
        assertFalse(Files.exists(tmp.resolve("outdir/new.txt")));
        assertFalse(Files.exists(tmp.resolve("not-yet.txt")), "a dangling link must not create its target");
        // Links inside the project and new files still work.
        assertEquals("inside", files.read(Map.of("path", "in.txt")).get("content"));
        files.write(Map.of("path", "sub/new.txt", "content", "y"));
        assertEquals("y", files.read(Map.of("path", "sub/new.txt")).get("content"));
    }

    /** A page reached by DNS rebinding is same-origin for the browser; its Host header still names the foreign host. */
    @Test
    void httpAnswersOnlyThisMachinesNames() {
        for (String ok : List.of("localhost", "localhost:7777", "127.0.0.1:7777", "LOCALHOST:1", "[::1]:7777", "[::1]")) {
            assertTrue(RpcServer.isLocalHost(ok), ok);
        }
        for (String bad : new String[] {null, "", "attacker.example:7777", "localhost.attacker.example", "127.0.0.1.attacker.example:80",
                "localhost:7777@attacker.example", "localhost:x", "[::1].attacker.example", "10.0.0.5:7777"}) {
            assertFalse(RpcServer.isLocalHost(bad), String.valueOf(bad));
        }
    }

    @Test
    void httpRefusesForeignHostAndOrigin() throws Exception {
        RpcHandler echo = new RpcHandler() {
            public Object call(String method, Map<String, Object> params) {
                return Json.o().with("pong", true);
            }

            public Map<String, Object> describe() {
                return Json.o();
            }
        };
        com.sun.net.httpserver.HttpServer server = new RpcServer(echo, 5000).serveHttp(0, null);
        try {
            int port = server.getAddress().getPort();
            assertEquals(200, post(port, "127.0.0.1:" + port, null));
            assertEquals(200, post(port, "localhost:" + port, "http://localhost:" + port));
            assertEquals(403, post(port, "attacker.example:" + port, null));
            assertEquals(403, post(port, "127.0.0.1:" + port, "http://attacker.example:" + port));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void scopedHttpRequestsNeverFallBackToTheOpenProject(@TempDir Path tmp) throws Exception {
        ProjectFiles legacy = new ProjectFiles();
        Files.writeString(tmp.resolve("data.txt"), "legacy");
        legacy.open(Map.of("dir", tmp.toString()));
        Path other = Files.createDirectory(tmp.resolve("other"));
        Files.writeString(other.resolve("data.txt"), "other");
        RpcHandler handler = new RpcHandler() {
            public Object call(String method, Map<String, Object> params) throws Exception {
                return call(method, params, legacy);
            }

            public Object call(String method, Map<String, Object> params, ProjectFiles project) throws Exception {
                return project.read(params);
            }

            public Map<String, Object> describe() {
                return Json.o();
            }
        };
        var server = new RpcServer(handler, 5000).serveHttp(0, null);
        try {
            var uri = new java.net.URI("http", null, server.getAddress().getHostString(), server.getAddress().getPort(),
                    "/project/rpc", null, null);
            var client = java.net.http.HttpClient.newHttpClient();
            Json.Obj request = Json.o().with("method", "file.read").with("params", Map.of("path", "data.txt"));
            assertTrue(scopedPost(client, uri, request).contains("requires projectRoot"));
            assertTrue(scopedPost(client, uri, request.with("projectRoot", true)).contains("requires projectRoot"));
            assertTrue(scopedPost(client, uri, request.with("projectRoot", null)).contains("No project folder is open"));
            assertTrue(scopedPost(client, uri, request.with("projectRoot", tmp.resolve("missing").toString()))
                    .contains("Project folder is unavailable"));
            var response = Json.parseObject(scopedPost(client, uri, request.with("projectRoot", other.toString())));
            assertEquals("other", Json.obj(response, "result").get("content"));
            request.with("params", Map.of("path", "data.txt", "baseDir", tmp.toString()));
            assertTrue(scopedPost(client, uri, request).contains("not a baseDir override"));
            assertEquals("legacy", legacy.read(Map.of("path", "data.txt")).get("content"));
        } finally {
            server.stop(0);
        }
    }

    /**
     * A deleted or renamed project folder fails only the calls that need it: engine.info and calls without project
     * files still answer, and nothing falls back to the engine's open project.
     */
    @Test
    void anUnavailableProjectFolderFailsOnlyProjectCalls(@TempDir Path tmp) throws Exception {
        ProjectFiles legacy = new ProjectFiles();
        Files.writeString(tmp.resolve("data.txt"), "legacy");
        legacy.open(Map.of("dir", tmp.toString()));
        RpcHandler handler = new RpcHandler() {
            public Object call(String method, Map<String, Object> params) throws Exception {
                return call(method, params, legacy);
            }

            public Object call(String method, Map<String, Object> params, ProjectFiles project) throws Exception {
                return switch (method) {
                    case "engine.info" -> describe();
                    case "format" -> "formatted"; // a call without project files
                    case "run" -> String.valueOf(project.root()); // a run that takes the project as its base folder
                    default -> project.read(params);
                };
            }

            public Map<String, Object> describe() {
                return Json.o().with("name", "test-engine");
            }
        };
        var server = new RpcServer(handler, 5000);
        String missing = tmp.resolve("renamed").toString();
        java.util.function.Function<String, Map<String, Object>> call = method -> server.handle(Json.o().with("id", 1)
                .with("method", "project.request").with("params", Json.o().with("method", method)
                        .with("params", Map.of("path", "data.txt")).with("projectRoot", missing)));
        assertEquals("test-engine", Json.obj(call.apply("engine.info"), "result").get("name"));
        assertEquals("formatted", call.apply("format").get("result"));
        for (String method : List.of("run", "file.read")) {
            var error = Json.obj(call.apply(method), "error");
            assertTrue(Json.str(error, "message", "").startsWith("Project folder is unavailable: " + missing), error::toString);
        }
        var files = ProjectFiles.scoped(missing);
        assertThrows(IllegalArgumentException.class, files::root);
        assertThrows(IllegalArgumentException.class, files::listing);
        assertThrows(IllegalArgumentException.class, () -> files.resolve("data.txt"));
        assertThrows(IllegalArgumentException.class, ProjectFiles.scoped("relative/path")::root);
        assertNull(ProjectFiles.scoped(null).root());
    }

    private static String scopedPost(java.net.http.HttpClient client, java.net.URI uri, Json.Obj request) throws Exception {
        var httpRequest = java.net.http.HttpRequest.newBuilder(uri).header("X-Cpiwb", "1")
                .header("Content-Type", "application/json").timeout(java.time.Duration.ofSeconds(5))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(Json.write(request))).build();
        var response = client.send(httpRequest, java.net.http.HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        return response.body();
    }

    /** A raw request: java.net.http does not let a caller set Host. */
    private static int post(int port, String host, String origin) throws Exception {
        String body = "{\"id\":1,\"method\":\"ping\"}";
        try (java.net.Socket s = new java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port)) {
            s.getOutputStream().write(("POST /rpc HTTP/1.1\r\nHost: " + host + "\r\n" + (origin == null ? "" : "Origin: " + origin + "\r\n")
                    + "X-Cpiwb: 1\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body)
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            String status = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream())).readLine();
            return Integer.parseInt(status.split(" ")[1]);
        }
    }

    @Test
    void textTakesTheEncodingItsXmlDeclarationNames(@TempDir Path tmp) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><a>Müller</a>";
        assertEquals(java.nio.charset.StandardCharsets.ISO_8859_1, TextFiles.declaredCharset(xml));
        assertNull(TextFiles.declaredCharset("<a>encoding=\"ISO-8859-1\"</a>"));
        assertNull(TextFiles.declaredCharset("<?xml version='1.0' encoding='no-such-charset'?><a/>"));
        SimExchange in = SimExchange.fromJson(Json.o().with("body", xml));
        assertEquals("ISO-8859-1", in.getCharset().name());
        assertEquals(xml, new String(in.getBody(), java.nio.charset.StandardCharsets.ISO_8859_1));
        // A character the encoding lacks is an error, not a silent "?".
        IllegalArgumentException lacks = assertThrows(IllegalArgumentException.class,
                () -> SimExchange.fromJson(Json.o().with("body", xml.replace("Müller", "5 €"))));
        assertTrue(lacks.getMessage().contains("'€' in line 1"), lacks.getMessage());
        // An explicit encoding wins, and plain text stays UTF-8.
        assertEquals("UTF-8", SimExchange.fromJson(Json.o().with("body", xml).with("encoding", "UTF-8")).getCharset().name());
        assertEquals("UTF-8", SimExchange.fromJson(Json.o().with("body", "Müller")).getCharset().name());

        // Files: read and written in the declared encoding, so the file stays what its declaration says.
        Files.write(tmp.resolve("latin1.xml"), xml.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        Files.write(tmp.resolve("binary.bin"), new byte[] {(byte) 0xC3, (byte) 0x28, 0, 1});
        ProjectFiles files = new ProjectFiles();
        files.open(Json.o().with("dir", tmp.toString()));
        assertEquals(xml, files.read(Json.o().with("path", "latin1.xml")).get("content"));
        files.write(Json.o().with("path", "copy.xml").with("content", xml));
        assertEquals(-1, java.util.Arrays.mismatch(Files.readAllBytes(tmp.resolve("latin1.xml")), Files.readAllBytes(tmp.resolve("copy.xml"))));
        // Saving a character the declared encoding lacks is an error too, not a "?" in the file.
        IllegalArgumentException lost = assertThrows(IllegalArgumentException.class,
                () -> files.write(Json.o().with("path", "euro.xml").with("content", xml.replace("Müller", "5 €"))));
        assertTrue(lost.getMessage().contains("'€' in line 1"), lost.getMessage());
        assertFalse(Files.exists(tmp.resolve("euro.xml")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> files.read(Json.o().with("path", "binary.bin")));
        assertTrue(e.getMessage().contains("not UTF-8"), e.getMessage());
    }

    @Test
    void initWritesValidJsonForAnyFolderName(@TempDir Path tmp) throws Exception {
        Path dir;
        try {
            dir = Files.createDirectories(tmp.resolve("we\"ird"));
        } catch (java.nio.file.InvalidPathException e) {
            // Windows allows no quote in a file name, so the case cannot arise there.
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "no quotes in file names here");
            return;
        }
        new ProjectFiles().open(Json.o().with("dir", dir.toString()).with("init", true));
        assertEquals("we\"ird", Json.parseObject(Files.readString(dir.resolve("cpi-workbench.json"))).get("name"));
    }

    @Test
    void createMakesANewProjectFolderButNeverReusesOne(@TempDir Path tmp) throws Exception {
        Path dir = tmp.resolve("Order_Replication");
        var r = new ProjectFiles().open(Json.o().with("dir", dir.toString()).with("create", true).with("init", true));
        assertEquals(true, r.get("isProject"));
        assertTrue(Files.isDirectory(dir.resolve("platform")));
        IllegalArgumentException again = assertThrows(IllegalArgumentException.class,
                () -> new ProjectFiles().open(Json.o().with("dir", dir.toString()).with("create", true)));
        assertTrue(again.getMessage().startsWith("exists already"), again.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new ProjectFiles().open(Json.o().with("dir", tmp.resolve("missing/child").toString()).with("create", true)));
        assertFalse(Files.exists(tmp.resolve("missing")));
    }

    @Test
    void aCaseWithAnUnknownProfileIsAnErrorNotSkipped(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("case.json"), "{\"step\":\"xslt\",\"profile\":\"saxon-he-9\"}");
        TestRunner.CaseResult r = new TestRunner(null, "saxon-he-9.9").run(tmp.resolve("case.json"));
        assertEquals("error", r.status);
        assertTrue(r.messages.get(0).contains("Unknown profile 'saxon-he-9'"), r.messages.toString());
        Files.writeString(tmp.resolve("case.json"), "{\"step\":\"xslt\",\"profile\":\"groovy-1.x\"}");
        assertEquals("skipped", new TestRunner(null, "saxon-he-9.9").run(tmp.resolve("case.json")).status);
    }

    @Test
    void xmlCompareLeavesOutIgnoredNodes() {
        String expected = "<o><id>1</id><t ts=\"a\">x</t></o>";
        String actual = "<o><id>2</id><t ts=\"b\">x</t></o>";
        assertTrue(TestRunner.compare(expected, actual, "xml").contains("expected text '1'"));
        assertTrue(TestRunner.compare(expected, actual, "xml", List.of("//id"), Map.of()).contains("attributes differ"), "only what is named");
        assertNull(TestRunner.compare(expected, actual, "xml", List.of("//id", "//t/@ts"), Map.of()));
        assertNull(TestRunner.compare(expected, actual, "xml", List.of("//id/text()", "o/t/@ts"), Map.of()));
        // On one side only, and an element whose ancestor an earlier rule removed.
        assertNull(TestRunner.compare("<o><t>x</t></o>", "<o><h><id>2</id></h><t>x</t></o>", "xml", List.of("//h", "//id"), Map.of()));
        // Mixed content: the text around a removed element is one text again.
        assertNull(TestRunner.compare("<a>x<t/>y</a>", "<a>xy</a>", "xml", List.of("//t"), Map.of()));
        // What is left still has to match.
        assertTrue(TestRunner.compare("<o><id>1</id><v>a</v></o>", "<o><id>2</id><v>b</v></o>", "xml", List.of("//id"), Map.of()).contains("expected text 'a'"));

        // XPath 1.0: a plain name does not match in a namespace, and the difference says so.
        String ns = "<o xmlns=\"urn:x\"><Created>%s</Created></o>";
        String diff = TestRunner.compare(ns.formatted("1"), ns.formatted("2"), "xml", List.of("//Created"), Map.of());
        assertTrue(diff.contains("expected text '1'") && diff.contains("expect.ignore matched no node: //Created"), diff);
        assertNull(TestRunner.compare(ns.formatted("1"), ns.formatted("2"), "xml", List.of("//*[local-name()='Created']"), Map.of()));
        assertNull(TestRunner.compare(ns.formatted("1"), ns.formatted("2"), "xml", List.of("//x:Created"), Map.of("x", "urn:x")));
        assertNull(TestRunner.compare("<o xml:lang=\"de\"/>", "<o xml:lang=\"en\"/>", "xml", List.of("//@xml:lang"), Map.of()));
        // A rule that matches nothing is not an error while the rest is equal (the node may be optional).
        assertNull(TestRunner.compare("<o/>", "<o/>", "xml", List.of("//Created"), Map.of()));

        for (String bad : List.of("//id[", "count(//id)", "'text'", "//p:id", "/", "/*", "//id | /o")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> TestRunner.compare(expected, actual, "xml", List.of(bad), Map.of()), bad);
            assertTrue(e.getMessage().startsWith("expect.ignore '" + bad + "'"), e.getMessage());
        }
    }

    @Test
    void aCaseWithIgnoreRunsAndAWrongRuleIsAnError(@TempDir Path tmp) throws Exception {
        String[] body = {"<o><id>2</id><v>a</v></o>"};
        RpcHandler step = new RpcHandler() {
            @Override
            public Object call(String method, Map<String, Object> params) {
                return Json.o().with("ok", true).with("output", Json.o().with("body", body[0]));
            }

            @Override
            public Map<String, Object> describe() {
                return Map.of();
            }
        };
        TestRunner runner = new TestRunner(step, null).register("xslt", (tc, dir, root, params) -> "xslt.run");
        String c = "{\"step\":\"xslt\",\"expect\":{\"body\":\"<o><id>1</id><v>a</v></o>\"%s}}";
        Path file = tmp.resolve("case.json");
        Files.writeString(file, c.formatted(""));
        assertEquals("failed", runner.run(file).status);
        Files.writeString(file, c.formatted(",\"ignore\":[\"//id\"]"));
        TestRunner.CaseResult ok = runner.run(file);
        assertEquals("passed", ok.status, ok.messages.toString());
        // Rules that cannot apply: not a list of strings, a comparison as text, no expected body, no XPath.
        for (String wrong : List.of(",\"ignore\":\"//id\"", ",\"ignore\":[1]", ",\"ignore\":[\"//id\"],\"compare\":\"text\"", ",\"ignore\":[\"//id[\"]")) {
            Files.writeString(file, c.formatted(wrong));
            TestRunner.CaseResult r = runner.run(file);
            assertEquals("error", r.status, wrong);
            assertTrue(r.messages.get(0).contains("expect.ignore"), r.messages.toString());
        }
        Files.writeString(file, "{\"step\":\"xslt\",\"expect\":{\"ignore\":[\"//id\"]}}");
        assertEquals("error", runner.run(file).status);
        // A prefix is bound by expect.namespaces, and unknown without it.
        body[0] = "<o xmlns='urn:n'><id>2</id></o>";
        String n = "{\"step\":\"xslt\",\"expect\":{\"body\":\"<o xmlns='urn:n'><id>1</id></o>\",\"ignore\":[\"//n:id\"]%s}}";
        Files.writeString(file, n.formatted(",\"namespaces\":{\"n\":\"urn:n\"}"));
        assertEquals("passed", runner.run(file).status, runner.run(file).messages.toString());
        Files.writeString(file, n.formatted(""));
        TestRunner.CaseResult unbound = runner.run(file);
        assertEquals("error", unbound.status);
        assertTrue(unbound.messages.get(0).contains("the prefix 'n' is not in expect.namespaces"), unbound.messages.toString());
    }

    @Test
    void jsonCompareIgnoresMemberOrderAndLeavesOutPointers() {
        assertNull(TestRunner.compare("{\"a\":1,\"b\":[1,2]}", "{ \"b\": [1, 2.0], \"a\": 1 }", "json"));
        assertEquals("at /b/1: expected 2 but was 3", TestRunner.compare("{\"a\":1,\"b\":[1,2]}", "{\"a\":1,\"b\":[1,3]}", "json"));
        assertEquals("at /a: expected \"x\" but the member is missing", TestRunner.compare("{\"a\":\"x\"}", "{}", "json"));
        assertEquals("at /z: unexpected member true", TestRunner.compare("{}", "{\"z\":true}", "json"));
        assertEquals("at /: expected 1 elements but there are 2", TestRunner.compare("[1]", "[1,2]", "json"));
        assertEquals("at /a~1b: expected null but was 0", TestRunner.compare("{\"a/b\":null}", "{\"a/b\":0}", "json"));
        assertTrue(TestRunner.compare("{", "{}", "json").startsWith("cannot compare as JSON"));

        String expected = "{\"order\":{\"id\":\"1\",\"createdAt\":\"2026-01-01\",\"items\":[{\"uuid\":\"a\",\"n\":1},{\"uuid\":\"b\",\"n\":2}]}}";
        String actual = "{\"order\":{\"id\":\"1\",\"createdAt\":\"2026-11-16\",\"items\":[{\"uuid\":\"x\",\"n\":1},{\"uuid\":\"y\",\"n\":2}]}}";
        assertNotNull(TestRunner.compare(expected, actual, "json"));
        assertNull(TestRunner.compare(expected, actual, "json", List.of("/order/createdAt", "/order/items/*/uuid"), Map.of()));
        // The rules index the documents as written: the first two elements, not the first and the third.
        assertNull(TestRunner.compare("{\"b\":[1,2,3]}", "{\"b\":[8,9,3]}", "json", List.of("/b/0", "/b/1"), Map.of()));
        String diff = TestRunner.compare(expected, actual, "json", List.of("/order/created", "/order/items/*/uuid"), Map.of());
        assertTrue(diff.startsWith("at /order/createdAt") && diff.contains("expect.ignore matched nothing: /order/created"), diff);
        for (String bad : List.of("", "order/id")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> TestRunner.compare(expected, actual, "json", List.of(bad), Map.of()));
            assertTrue(e.getMessage().startsWith("expect.ignore '" + bad + "'"), e.getMessage());
        }
    }

    @Test
    void testRunExitCodes() {
        Map<String, Object> none = Json.o().with("results", List.of()).with("passed", 0).with("failed", 0).with("skipped", 0);
        assertEquals(1, Cli.printTestResults(none, true, false));
        Map<String, Object> skipped = Json.o().with("results", List.of(Json.o().with("status", "skipped").with("name", "x").with("ms", 0).with("messages", List.of())))
                .with("passed", 0).with("failed", 0).with("skipped", 1);
        assertEquals(0, Cli.printTestResults(skipped, true, false));
        assertEquals(1, Cli.printTestResults(skipped, true, true));
    }

    private static Map<String, Object> caseResult(String status, String name, int ms, String... messages) {
        return Json.o().with("status", status).with("name", name).with("ms", ms).with("messages", List.of(messages));
    }

    @Test
    void junitReportHasOneTestCasePerCase() throws Exception {
        // A quote, markup, a line break, a control character and a lone surrogate: all of it may be quoted from an input.
        String odd = "Expected <a x=\"1\"> & got\n\tline 2 \u0001 \uD83D end";
        Map<String, Object> r = Json.o().with("results", List.of(
                        caseResult("passed", "order & <invoice>", 1500),
                        caseResult("failed", "wrong body", 12, odd, "second message"),
                        caseResult("error", "broken", 3, "IOException: no such file"),
                        caseResult("skipped", "other engine", 0, "Profile 'groovy-1.x' is handled by another engine"),
                        caseResult("skipped", "no message", 0)))
                .with("passed", 1).with("failed", 2).with("skipped", 2);
        String xml = Cli.junitXml(r, "saxon-he-12");
        assertFalse(xml.contains("\r"), "LF on every computer");
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        org.w3c.dom.Element suite = f.newDocumentBuilder()
                .parse(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))).getDocumentElement();
        assertEquals("testsuite", suite.getTagName());
        assertEquals("saxon-he-12", suite.getAttribute("name"));
        assertEquals("5|1|1|2|1.515", String.join("|", suite.getAttribute("tests"), suite.getAttribute("failures"),
                suite.getAttribute("errors"), suite.getAttribute("skipped"), suite.getAttribute("time")));
        org.w3c.dom.NodeList cases = suite.getElementsByTagName("testcase");
        assertEquals(5, cases.getLength());
        org.w3c.dom.Element passed = (org.w3c.dom.Element) cases.item(0);
        assertEquals("order & <invoice>", passed.getAttribute("name"));
        assertEquals("saxon-he-12", passed.getAttribute("classname"));
        assertEquals("1.500", passed.getAttribute("time"));
        assertEquals(0, passed.getChildNodes().getLength());
        org.w3c.dom.Element failure = (org.w3c.dom.Element) ((org.w3c.dom.Element) cases.item(1)).getElementsByTagName("failure").item(0);
        // What XML 1.0 cannot hold is replaced; the line break and the tab survive in the attribute.
        String readable = odd.replace('\u0001', '\uFFFD').replace('\uD83D', '\uFFFD');
        assertEquals(readable, failure.getAttribute("message"));
        assertEquals(readable + "\nsecond message", failure.getTextContent());
        org.w3c.dom.Element error = (org.w3c.dom.Element) ((org.w3c.dom.Element) cases.item(2)).getElementsByTagName("error").item(0);
        assertEquals("IOException: no such file", error.getAttribute("message"));
        assertEquals("Profile 'groovy-1.x' is handled by another engine",
                ((org.w3c.dom.Element) ((org.w3c.dom.Element) cases.item(3)).getElementsByTagName("skipped").item(0)).getAttribute("message"));
        assertEquals("skipped", ((org.w3c.dom.Element) ((org.w3c.dom.Element) cases.item(4)).getElementsByTagName("skipped").item(0)).getAttribute("message"));
        // A pair of surrogates is one character and stays.
        assertEquals("\uD83D\uDE00", Cli.xml("\uD83D\uDE00", true));
    }

    @Test
    void junitOptionWritesTheReportAndKeepsTheExitCode(@TempDir Path tmp) throws Exception {
        Map<String, Object> ok = Json.o().with("results", List.of(caseResult("passed", "a", 1))).with("passed", 1).with("failed", 0).with("skipped", 0);
        Map<String, Object> failed = Json.o().with("results", List.of(caseResult("failed", "a", 1, "Body differs")))
                .with("passed", 0).with("failed", 1).with("skipped", 0);
        Path report = tmp.resolve("new folder/report.xml");
        assertEquals(0, Cli.testCommand(ok, new Cli.Args(new String[] {"test", "tests", "--junit", report.toString(), "--json"}), "groovy-1.x"));
        assertTrue(Files.readString(report).contains("<testsuite name=\"groovy-1.x\" tests=\"1\" failures=\"0\""), Files.readString(report));
        assertEquals(1, Cli.testCommand(failed, new Cli.Args(new String[] {"test", "--junit", report.toString()}), "groovy-1.x"));
        assertTrue(Files.readString(report).contains("<failure message=\"Body differs\""), "a second run replaces the report");
        // The file's name is not taken for the path of the cases.
        assertNull(new Cli.Args(new String[] {"test", "--junit", report.toString()}).positional(1));
        // No file named: not a report called "--json", and not silence.
        assertEquals(2, Cli.testCommand(ok, new Cli.Args(new String[] {"test", "tests", "--junit"}), "groovy-1.x"));
        assertEquals(2, Cli.testCommand(ok, new Cli.Args(new String[] {"test", "tests", "--junit", "--json"}), "groovy-1.x"));
        assertFalse(Files.exists(Path.of("--json")));
        // A report that cannot be written fails the command although every case passed.
        assertEquals(1, Cli.testCommand(ok, new Cli.Args(new String[] {"test", "tests", "--junit", tmp.toString()}), "groovy-1.x"));
        // Without the option nothing changes.
        assertEquals(0, Cli.testCommand(ok, new Cli.Args(new String[] {"test", "tests"}), "groovy-1.x"));
    }

    /** Browser mode: the supervising process starts the same engine again, marked as the one that serves. */
    @Test
    void relaunchCommandIsThisCommandLineAsWorker() {
        List<String> c = RpcServer.relaunchCommand(new String[] {"serve", "--http", "7777"});
        assertTrue(c != null && c.size() > 5, String.valueOf(c));
        assertEquals(List.of("serve", "--http", "7777", RpcServer.WORKER), c.subList(c.size() - 4, c.size()));
        assertTrue(Files.isRegularFile(Path.of(c.get(0))), c.get(0));
        assertEquals("7777", new Cli.Args(c.subList(c.size() - 4, c.size()).toArray(new String[0])).get("--http"));
    }

    @Test
    void aCaseFileMayStartWithAByteOrderMark(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("case.json"), "\uFEFF{\"step\":\"xslt\",\"profile\":\"groovy-1.x\"}");
        TestRunner.CaseResult r = new TestRunner(null, "saxon-he-9.9").run(tmp.resolve("case.json"));
        assertEquals("skipped", r.status, r.messages.toString());
    }

    /** A project beyond the limit names how many entries it has: the list is cut, not silently. */
    @Test
    void aCutFileListSaysHowManyThereAre(@TempDir Path tmp) throws Exception {
        for (int i = 0; i < ProjectFiles.MAX_LISTED + 3; i++) {
            Files.createFile(tmp.resolve("f" + i + ".txt"));
        }
        Map<String, Object> r = new ProjectFiles().open(Map.of("dir", tmp.toString()));
        assertEquals(ProjectFiles.MAX_LISTED, ((List<?>) r.get("files")).size());
        assertEquals(ProjectFiles.MAX_LISTED + 3, r.get("filesTotal"));
    }
    @Test
    void collectionsAndGStringsCanBeCarriedToTheNextRun() {
        Map<String, Object> state = new java.util.concurrent.ConcurrentHashMap<>();
        state.put("n", 1);
        state.put("list", new java.util.ArrayList<>(List.of("a", new java.math.BigDecimal("2.5"), true)));
        Map<String, Object> before = new java.util.LinkedHashMap<>();
        before.put("state", state);
        before.put("b", new StringBuilder("q"));
        Object rows = Json.parse(Json.write(TypedValue.writeList(before)));
        Map<String, Object> after = TypedValue.readMap(rows);
        assertEquals(java.util.concurrent.ConcurrentHashMap.class, after.get("state").getClass());
        assertEquals(state, after.get("state"));
        assertEquals("q", after.get("b").toString());

        // A value JSON would change (a Long) makes the collection one that is not carried.
        before.put("state", new java.util.ArrayList<>(List.of(1L)));
        assertFalse(Json.write(TypedValue.writeList(before)).contains("\"json\""));
    }

}
