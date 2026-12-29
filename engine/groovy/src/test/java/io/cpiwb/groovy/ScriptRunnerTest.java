package io.cpiwb.groovy;

import io.cpiwb.core.Json;
import io.cpiwb.groovy.camel.Launcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs on both engines (groovy-v1 and groovy-v2 modules share this source). */
@SuppressWarnings("unchecked")
class ScriptRunnerTest {

    static final GroovyEngine ENGINE = Launcher.engine();
    static final boolean V2 = "groovy-2.x".equals(ENGINE.describe().get("profile"));
    static final String IMPORT = V2 ? "import com.sap.it.script.v2.api.Message\n"
            : "import com.sap.gateway.ip.core.customdev.util.Message\n";

    static Map<String, Object> run(String script, Map<String, Object> input, Map<String, Object> extra) throws Exception {
        Json.Obj req = Json.o().with("script", Json.o().with("content", script).with("path", "scripts/test.groovy"))
                .with("input", input);
        if (extra != null) {
            req.putAll(extra);
        }
        return (Map<String, Object>) ENGINE.call("groovy.run", req);
    }

    static Map<String, Object> in(String body, List<Object> headers, List<Object> props) {
        return Json.o().with("body", body).with("headers", headers).with("properties", props);
    }

    static Map<String, Object> hv(String name, String value, String type) {
        return Json.o().with("name", name).with("value", value).with("type", type);
    }

    static Map<String, Object> out(Map<String, Object> r) {
        return Json.obj(r, "output");
    }

    static Map<String, Object> entry(Map<String, Object> r, String list, String name) {
        for (Object o : Json.arr(out(r), list)) {
            Map<String, Object> m = (Map<String, Object>) o;
            if (name.equals(m.get("name"))) {
                return m;
            }
        }
        return null;
    }

    @Test
    void modifiesBodyHeadersAndProperties() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def body = message.getBody(String)\n"
                + "  message.setBody(body.toUpperCase())\n"
                + "  message.setHeader('Count', 3)\n"
                + "  message.setProperty('Seen', message.getHeaders().get('In') + '!')\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("<a>x</a>", List.of(hv("In", "hello", "String")), List.of()), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("<A>X</A>", out(r).get("body"));
        assertEquals("Integer", entry(r, "headers", "Count").get("type"));
        assertEquals("hello!", entry(r, "properties", "Seen").get("value"));
        assertEquals(List.of("Count"), Json.obj(Json.obj(r, "changes"), "headers").get("added"));
    }

    @Test
    void camelTypeConversionAndCaseInsensitiveHeaders() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def bytes = message.getBody(byte[])\n"
                + "  def reader = message.getBody(java.io.Reader)\n"
                + "  message.setProperty('len', bytes.length)\n"
                + "  message.setProperty('asInt', message.getHeader('Num', Integer))\n"
                + "  message.setProperty('ci', message.getHeaders().get('content-type'))\n"
                + "  message.setProperty('size', message.getBodySize())\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("äb", List.of(hv("Num", "42", "String"), hv("Content-Type", "text/plain", "String")),
                List.of()), Json.o().with("options", Json.o().with("bodyType", "InputStream")));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("3", entry(r, "properties", "len").get("value"));
        assertEquals("Integer", entry(r, "properties", "asInt").get("type"));
        assertEquals("42", entry(r, "properties", "asInt").get("value"));
        assertEquals("text/plain", entry(r, "properties", "ci").get("value"));
    }

    @Test
    void messageLogAndConsole() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def log = messageLogFactory.getMessageLog(message)\n"
                + "  log?.setStringProperty('Order', '42')\n"
                + "  log?.addCustomHeaderProperty('PO', '4711')\n"
                + "  log?.addAttachmentAsString('Payload', message.getBody(String), 'text/plain')\n"
                + "  println 'from println'\n"
                + "  System.out.println('from System.out')\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("<x/>", List.of(), List.of()), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        Map<String, Object> mpl = Json.obj(r, "mpl");
        assertEquals(1, Json.arr(mpl, "properties").size());
        assertEquals("4711", ((Map<String, Object>) Json.arr(mpl, "customHeaders").get(0)).get("value"));
        assertEquals("<x/>", ((Map<String, Object>) Json.arr(mpl, "attachments").get(0)).get("content"));
        assertTrue(Json.str(r, "console", "").contains("from println"));
        assertTrue(Json.str(r, "console", "").contains("from System.out"));

        Map<String, Object> off = run(s, in("<x/>", List.of(), List.of()),
                Json.o().with("platform", Json.o().with("mplEnabled", false)));
        assertTrue(Json.bool(off, "ok", false), () -> Json.write(off));
        assertEquals(0, Json.arr(Json.obj(off, "mpl"), "attachments").size());
    }

    @Test
    void secureStoreAndValueMapping() throws Exception {
        String s = IMPORT
                + "import com.sap.it.api.ITApiFactory\n"
                + "import com.sap.it.api.securestore.SecureStoreService\n"
                + "import com.sap.it.api.mapping.ValueMappingApi\n"
                + "def Message processData(Message message) {\n"
                + "  def cred = ITApiFactory.getService(SecureStoreService, null).getUserCredential('SFTP')\n"
                + "  message.setProperty('user', cred.getUsername())\n"
                + "  message.setProperty('pass', new String(cred.getPassword()))\n"
                + "  def vm = ITApiFactory.getApi(ValueMappingApi, null)\n"
                + "  message.setProperty('plant', vm.getMappedValue('S4', 'Plant', '1000', 'Shop', 'Warehouse'))\n"
                + "  message.setProperty('none', vm.getMappedValue('S4', 'Plant', '9999', 'Shop', 'Warehouse'))\n"
                + "  return message\n}";
        Map<String, Object> platform = Json.o()
                .with("credentials", Json.o().with("SFTP", Json.o().with("username", "u1").with("password", "secret")))
                .with("valueMappings", List.of(Json.o().with("sourceAgency", "S4").with("sourceIdentifier", "Plant")
                        .with("sourceValue", "1000").with("targetAgency", "Shop").with("targetIdentifier", "Warehouse")
                        .with("targetValue", "WH-A")));
        Map<String, Object> r = run(s, in("", List.of(), List.of()), Json.o().with("platform", platform));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("u1", entry(r, "properties", "user").get("value"));
        assertEquals("secret", entry(r, "properties", "pass").get("value"));
        assertEquals("WH-A", entry(r, "properties", "plant").get("value"));
        assertNull(entry(r, "properties", "none"), "a null property value is not stored by Camel");
        assertTrue(Json.arr(r, "apiCalls").size() >= 4);

        Map<String, Object> missing = run(s, in("", List.of(), List.of()), Json.o().with("platform", Json.o()));
        assertFalse(Json.bool(missing, "ok", true));
        assertTrue(Json.write(missing).contains("SecureStoreException"), () -> Json.write(missing));
    }

    @Test
    void compileErrorWithLine() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n  def x = \n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertFalse(Json.bool(r, "ok", true));
        assertEquals("compile", r.get("failedPhase"));
        Map<String, Object> d = (Map<String, Object>) Json.arr(r, "diagnostics").get(0);
        assertTrue(((Number) d.get("line")).intValue() >= 3, () -> Json.write(d));
    }

    @Test
    void runtimeErrorPointsToScriptLine() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def x = null\n"
                + "  x.foo()\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertFalse(Json.bool(r, "ok", true));
        assertEquals("runtime", r.get("failedPhase"));
        Map<String, Object> d = (Map<String, Object>) Json.arr(r, "diagnostics").get(0);
        assertEquals(4L, ((Number) d.get("line")).longValue(), () -> Json.write(r));
        assertTrue(Json.str(d, "message", "").contains("NullPointerException"));
    }

    @Test
    void missingFunction() throws Exception {
        String s = IMPORT + "def Message other(Message message) { message }";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertFalse(Json.bool(r, "ok", true));
        assertTrue(Json.write(r).contains("Function 'processData'"));
        // The functions it could have called are named; the script class's own (main, run) are not.
        assertTrue(Json.write(r).contains("The script's functions with one parameter: other."), () -> Json.write(r));
        Map<String, Object> custom = run(s, in("", List.of(), List.of()), Json.o().with("function", "other"));
        assertTrue(Json.bool(custom, "ok", false), () -> Json.write(custom));
    }

    @Test
    void groovyVersionDifferences() throws Exception {
        // groovy.util.XmlSlurper was removed in Groovy 4 (moved to groovy.xml): a classic 1.x -> 2.x break.
        String legacy = IMPORT + "def Message processData(Message message) {\n"
                + "  def root = new XmlSlurper().parseText(message.getBody(String))\n"
                + "  message.setProperty('n', root.i.size())\n  return message\n}";
        Map<String, Object> r = run(legacy, in("<r><i/><i/></r>", List.of(), List.of()), null);
        if (V2) {
            assertFalse(Json.bool(r, "ok", true), () -> Json.write(r));
            assertTrue(Json.write(r).contains("XmlSlurper"));
        } else {
            assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
            assertEquals("2", entry(r, "properties", "n").get("value"));
        }
        String json = IMPORT + "import groovy.json.JsonSlurper\nimport groovy.json.JsonOutput\n"
                + "def Message processData(Message message) {\n"
                + "  def o = new JsonSlurper().parseText(message.getBody(String))\n"
                + "  message.setBody(JsonOutput.toJson([sum: o.items.sum()]))\n  return message\n}";
        Map<String, Object> j = run(json, in("{\"items\":[1,2,3]}", List.of(), List.of()), null);
        assertEquals("{\"sum\":6}", out(j).get("body"), () -> Json.write(j));
        assertEquals(V2 ? "4.0.29" : "2.4.21", ENGINE.describe().get("groovy"));
    }

    @Test
    void wildcardImportIsLinted() throws Exception {
        String s = "import com.sap.gateway.ip.core.customdev.util.Message\nimport groovy.xml.*\n"
                + "def processData(message) { message }";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertTrue(Json.write(r).contains("Wildcard import"), () -> Json.write(r));
    }

    @Test
    void v2ImportsOnTheV1RuntimeExplainTheCompileError() throws Exception {
        String s = "import com.sap.it.script.v2.api.Message\nimport groovy.xml.XmlSlurper\n"
                + "def Message processData(Message message) {\n"
                + "  message.setProperty('root', new XmlSlurper().parseText(message.getBody(String)).name())\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("<a/>", List.of(), List.of()), null);
        String json = Json.write(r);
        assertEquals(V2, Json.bool(r, "ok", false), json);
        assertEquals(!V2, json.contains("Script API v2 needs a Groovy Script 2.x step"), json);
        assertEquals(!V2, json.contains("groovy.xml has it from Groovy 3 on"), json);
    }

    @Test
    void partnerDirectoryAndKeystore(@TempDir Path tmp) throws Exception {
        Path platformDir = Files.createDirectories(tmp.resolve("platform"));
        Path p12 = Path.of(getClass().getResource("/platform/test-keystore.p12").toURI());
        Files.copy(p12, platformDir.resolve("ks.p12"));
        java.security.KeyStore store = java.security.KeyStore.getInstance("PKCS12");
        try (java.io.InputStream ksIn = Files.newInputStream(p12)) {
            store.load(ksIn, "changeit".toCharArray());
        }
        Files.write(platformDir.resolve("partner.crt"), store.getCertificate("partner_cert").getEncoded());
        Files.writeString(platformDir.resolve("logo.bin"), "LOGO");
        Files.writeString(platformDir.resolve("partner-directory.json"), "{\"partners\": {\"P1\": {"
                + "\"parameters\": {\"ADDRESS\": \"https://p1.example\", \"ADDR_2\": \"b\", \"ADDRXY\": \"c\","
                + " \"XSD\": {\"contentType\": \"text/xml\", \"file\": \"logo.bin\"},"
                + " \"CERT\": {\"contentType\": \"crt\", \"file\": \"partner.crt\"}},"
                + "\"authorizedUsers\": [\"sb-user-1\"],"
                + "\"alternativePartners\": [{\"agency\": \"SAP\", \"scheme\": \"GLN\", \"id\": \"400\"}]}}}");
        Files.writeString(platformDir.resolve("keystore.json"), "{\"file\": \"ks.p12\", \"password\": \"changeit\"}");
        String s = IMPORT + "import com.sap.it.api.ITApiFactory\n"
                + "import com.sap.it.api.pd.PartnerDirectoryService\n"
                + "import com.sap.it.api.pd.BinaryData\n"
                + "import com.sap.it.api.keystore.KeystoreService\n"
                + "def Message processData(Message message) {\n"
                + "  def pd = ITApiFactory.getService(PartnerDirectoryService, null)\n"
                + "  def pid = pd.getPartnerId('SAP', 'GLN', '400')\n"
                + "  message.setProperty('pid', pid)\n"
                + "  message.setProperty('alt', pd.getAlternativePartnerId('SAP', 'GLN', pid))\n"
                + "  message.setProperty('address', pd.getParameter('ADDRESS', pid, String))\n"
                + "  BinaryData b = pd.getParameter('XSD', pid, BinaryData)\n"
                + "  message.setProperty('bin', new String(b.getData(), 'UTF-8') + ' ' + b.getContentType())\n"
                + "  message.setProperty('missing', String.valueOf(pd.getParameter('NOPE', pid, String)))\n"
                + "  message.setProperty('like', pd.getParameterIdsMatchingPattern('ADDR\\\\_%', pid, String).join(','))\n"
                + "  message.setProperty('strings', pd.getParameters(pid, String).keySet().join(','))\n"
                + "  message.setProperty('pdCert', pd.getCertificateParameter('CERT', pid).getSubjectX500Principal().getName())\n"
                + "  message.setProperty('owner', pd.getPartnerIdOfAuthorizedUser('sb-user-1'))\n"
                + "  message.setProperty('users', pd.getAuthorizedUsers(pid).join(','))\n"
                + "  try { pd.getParameter('ADDRESS', pid, Integer) } catch (IllegalArgumentException e) { message.setProperty('badType', e.message) }\n"
                + "  message.setProperty('noUsers', String.valueOf(pd.getAuthorizedUsers('NOPE')))\n"
                + "  try { pd.getParameter('', pid, String) } catch (IllegalArgumentException e) { message.setProperty('emptyId', e.message) }\n"
                + "  try { pd.getParameterIdsMatchingPattern('A]x[', pid, String) } catch (IllegalArgumentException e) { message.setProperty('bracket', e.message) }\n"
                + "  def ks = ITApiFactory.getService(KeystoreService, null)\n"
                + "  message.setProperty('alg', ks.getKeyPair('sim_key').getPrivate().getAlgorithm())\n"
                + "  message.setProperty('cert', ks.getCertificate('partner_cert').getSubjectX500Principal().getName())\n"
                + "  message.setProperty('chain', ks.getCertificateChain('sim_key').length)\n"
                + "  message.setProperty('noKey', String.valueOf(ks.getKey('partner_cert')))\n"
                + "  message.setProperty('unknown', String.valueOf(ks.getCertificate('nope')))\n"
                + "  message.setProperty('km', ks.getKeyManagers('sim_key').length)\n"
                + "  message.setProperty('tm', ks.getTrustManager().getAcceptedIssuers().length > 0)\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), Json.o().with("baseDir", tmp.toString()));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("P1", entry(r, "properties", "pid").get("value"));
        assertEquals("400", entry(r, "properties", "alt").get("value"));
        assertEquals("https://p1.example", entry(r, "properties", "address").get("value"));
        assertEquals("LOGO text/xml", entry(r, "properties", "bin").get("value"));
        assertEquals("null", entry(r, "properties", "missing").get("value"));
        assertEquals("ADDR_2", entry(r, "properties", "like").get("value"), "escaped _ matches only itself");
        assertEquals("ADDRESS,ADDR_2,ADDRXY", entry(r, "properties", "strings").get("value"));
        assertEquals("CN=cpiwb test", entry(r, "properties", "pdCert").get("value"));
        assertEquals("P1", entry(r, "properties", "owner").get("value"));
        assertEquals("sb-user-1", entry(r, "properties", "users").get("value"));
        // The tenant's texts and results (probes/results-tenant/2026-11-09/probe-platform-v1.json).
        assertEquals("The type java.lang.Integer is invalid. Allowed types are java.lang.String or com.sap.it.api.pd.BinaryData",
                entry(r, "properties", "badType").get("value"));
        assertEquals("null", entry(r, "properties", "noUsers").get("value"), "an unknown partner has no list");
        assertEquals("parameterId is empty", entry(r, "properties", "emptyId").get("value"));
        assertEquals("The pattern 'A]x[' contains the invalid character ']'", entry(r, "properties", "bracket").get("value"));
        assertEquals("RSA", entry(r, "properties", "alg").get("value"));
        assertEquals("CN=cpiwb test", entry(r, "properties", "cert").get("value"));
        assertEquals("1", entry(r, "properties", "chain").get("value"));
        assertEquals("null", entry(r, "properties", "noKey").get("value"), "a certificate entry has no key");
        assertEquals("null", entry(r, "properties", "unknown").get("value"), "SAP documents null for an unknown alias");
        assertEquals("1", entry(r, "properties", "km").get("value"));
        assertEquals("true", entry(r, "properties", "tm").get("value"));
    }

    @Test
    void oauthTokensNumberRangesAndUnknownServices() throws Exception {
        String s = IMPORT + "import com.sap.it.api.ITApiFactory\n"
                + "import com.sap.it.api.securestore.SecureStoreService\n"
                + "import com.sap.it.api.nrc.NumberRangeConfigurationService\n"
                + "import com.sap.it.api.exception.InvalidContextException\n"
                + "def Message processData(Message message) {\n"
                + "  def t = ITApiFactory.getService(SecureStoreService, null).getAccesTokenForOauth2ClientCredential('OAUTH')\n"
                + "  message.setProperty('token', t.getAccessToken() + ' ' + t.getTokenResponse().get('access_token'))\n"
                + "  def nr = ITApiFactory.getService(NumberRangeConfigurationService, null)\n"
                + "  def a = nr.getNextValuefromNumberRange('INV', 'c1')\n"
                + "  def b = nr.getNextValuefromNumberRange('INV', 'c1')\n"
                + "  def c = nr.getNextValuefromNumberRange('INV', 'c2')\n"
                + "  def d = nr.getNextValuefromNumberRange('INV', 'c3')\n"
                + "  message.setProperty('numbers', [a, b, c, d].join(','))\n"
                + "  try { ITApiFactory.getService(com.sap.it.api.ITApi, null) }"
                + " catch (InvalidContextException e) { message.setProperty('invalid', e.getMessage()) }\n"
                + "  return message\n}";
        Map<String, Object> platform = Json.o()
                .with("credentials", Json.o().with("OAUTH", Json.o().with("accessToken", "tok-1")))
                .with("numberRanges", Json.o().with("INV", Json.o().with("next", 98).with("min", 1).with("max", 99)
                        .with("fieldLength", 4).with("rotate", true)));
        Map<String, Object> r = run(s, in("", List.of(), List.of()), Json.o().with("platform", platform));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("tok-1 tok-1", entry(r, "properties", "token").get("value"));
        assertEquals("0098,0098,0099,0001", entry(r, "properties", "numbers").get("value"));
        assertTrue(String.valueOf(entry(r, "properties", "invalid").get("value")).startsWith("UnsupportedInSimulator"),
                () -> Json.write(r));
        long secureStoreCalls = Json.arr(r, "apiCalls").stream().filter(c -> "SecureStoreService".equals(((Map<?, ?>) c).get("api"))).count();
        assertEquals(1, secureStoreCalls, () -> Json.write(r));
    }

    @Test
    void soapHeadersItApiAndLibraryJars(@TempDir Path tmp) throws Exception {
        // A jar in the iFlow's src/main/resources/lib is on the script's class path.
        Path src = Files.createDirectories(tmp.resolve("src/demo"));
        Files.writeString(src.resolve("Util.java"), "package demo; public class Util { public static String hi() { return \"hi\"; } }");
        Path classes = Files.createDirectories(tmp.resolve("classes"));
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", classes.toString(), src.resolve("Util.java").toString());
        assertEquals(0, rc);
        Path project = Files.createDirectories(tmp.resolve("project"));
        Path lib = Files.createDirectories(project.resolve("iflows/Flow/src/main/resources/lib"));
        try (java.util.jar.JarOutputStream jar = new java.util.jar.JarOutputStream(Files.newOutputStream(lib.resolve("util.jar")))) {
            jar.putNextEntry(new java.util.jar.JarEntry("demo/Util.class"));
            jar.write(Files.readAllBytes(classes.resolve("demo/Util.class")));
            jar.closeEntry();
        }
        // Both messages have the SOAP header list: SAP's v1 interface and a tenant's v2 class (F49).
        String soap = "  def received = message.getSoapHeaders()\n"
                + "  message.setProperty('soapIn', received.size() + ':' + received[0].getQname().getLocalPart()"
                + " + ':' + received[0].getElement().getAttribute('id'))\n"
                + "  message.clearSoapHeaders()\n"
                + "  message.setSoapHeaders([new SoapHeader(new QName('urn:x', 'Out'), '<Out xmlns=\"urn:x\">1</Out>', true, null)])\n";
        String s = IMPORT + "import com.sap.gateway.ip.core.customdev.util.SoapHeader\n"
                + "import com.sap.it.api.ITApi\n"
                + "import javax.xml.namespace.QName\n"
                + "def Message processData(Message message) {\n"
                + soap
                + "  message.setProperty('lib', demo.Util.hi())\n"
                + "  message.setProperty('libFrom', demo.Util.protectionDomain.codeSource.location.toString())\n"
                + "  message.setProperty('itapi', ITApi.isInterface())\n"
                + "  return message\n}";
        Map<String, Object> input = in("", List.of(), List.of());
        input.put("soapHeaders", List.of(Json.o().with("name", "{urn:y}In").with("value", "<In xmlns=\"urn:y\" id=\"7\"/>")));
        Map<String, Object> r = (Map<String, Object>) ENGINE.call("groovy.run", Json.o()
                .with("script", Json.o().with("content", s).with("path", "iflows/Flow/src/main/resources/script/s.groovy"))
                .with("baseDir", project.toString()).with("input", input));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("hi", entry(r, "properties", "lib").get("value"));
        // Loaded from a copy: the project's jar stays unlocked (Windows) and can be replaced or deleted.
        String libFrom = String.valueOf(entry(r, "properties", "libFrom").get("value"));
        assertFalse(java.nio.file.Paths.get(java.net.URI.create(libFrom)).startsWith(project), libFrom);
        assertEquals("true", entry(r, "properties", "itapi").get("value"));
        assertEquals("1:In:7", entry(r, "properties", "soapIn").get("value"));
        Map<String, Object> out = (Map<String, Object>) Json.arr(r, "soapHeaders").get(0);
        assertEquals("{urn:x}Out", out.get("name"));
        assertEquals("<Out xmlns=\"urn:x\">1</Out>", out.get("value"));
        assertEquals(true, out.get("mustUnderstand"));
    }

    /** A {"file"} attachment is resolved by the engine inside the open project; without one it must not be empty. */
    @Test
    void anAttachmentFileWithoutAProjectIsAnError() {
        Map<String, Object> input = new java.util.LinkedHashMap<>(in("", List.of(), List.of()));
        input.put("attachments", List.of(Json.o().with("file", "note.txt")));
        String s = IMPORT + "def Message processData(Message message) { message }";
        Exception e = assertThrows(IllegalArgumentException.class, () -> run(s, input, null));
        assertTrue(e.getMessage().contains("note.txt") && e.getMessage().contains("project open"), e.getMessage());
    }

    @Test
    void attachmentsFollowThePublishedApi() throws Exception {
        String att = V2 ? "import com.sap.it.script.v2.api.attachment.DefaultAttachment as Att\n"
                : "import com.sap.gateway.ip.core.customdev.util.AttachmentWrapper as Att\n";
        String objects = V2 ? "getAttachmentObjects" : "getAttachmentWrapperObjects";
        String s = IMPORT + att + "import javax.activation.DataHandler\n"
                + "def Message processData(Message message) {\n"
                + "  def a = new Att(new DataHandler('hello', 'text/plain'))\n"
                + "  message.addAttachmentObject('a.txt', a)\n"
                + "  message.addAttachmentHeader('X-Tag', '1', a)\n"
                + "  message.addAttachmentHeader('x-tag', '2', a)\n"
                + "  message.getAttachments().put('b.txt', new DataHandler('bb', 'text/plain'))\n"
                + "  message.setProperty('tag', message.getAttachmentHeader('X-TAG', a) + '|' + a.getHeaderNames())\n"
                + "  message.setProperty('names', message." + objects + "().keySet().join(','))\n"
                + "  message.setProperty('size', message.getAttachmentsSize())\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("1,2|[x-tag]", entry(r, "properties", "tag").get("value"));
        assertEquals("a.txt,b.txt", entry(r, "properties", "names").get("value"));
        assertEquals("7", entry(r, "properties", "size").get("value"));
        assertEquals(2, Json.arr(r, "attachments").size());
    }

    @Test
    void scriptContextAndDefaultsFollowATenant() throws Exception {
        // A tenant's bindings, timezone, locale and keystore for unknown aliases (F48, F49, F52).
        String s = IMPORT + "import com.sap.it.api.ITApiFactory\n"
                + "import com.sap.it.api.keystore.KeystoreService\n"
                + "def Message processData(Message message) {\n"
                + "  message.setProperty('vars', binding.variables.keySet().sort().join(','))\n"
                + "  message.setProperty('file', binding.getVariable('javax.script.filename'))\n"
                + "  message.setProperty('tz', TimeZone.default.ID + ' ' + Locale.default)\n"
                + "  message.setProperty('upper', 'title'.toUpperCase())\n"
                + "  message.setProperty('key', String.valueOf(ITApiFactory.getService(KeystoreService, null).getKey('nope')))\n"
                + "  println 'to the console'\n"
                + (V2 ? "" : "  if (log) { log.logInfo('logged', 2); logger.logWarnings('careful') }\n")
                + "  return message\n}";
        Map<String, Object> r = (Map<String, Object>) ENGINE.call("groovy.run", Json.o()
                .with("script", Json.o().with("content", s).with("path", "script/ctx.groovy"))
                .with("input", in("", List.of(), List.of())));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals(V2 ? "javax.script.filename,messageLogFactory" : "javax.script.filename,log,logger,messageLogFactory",
                entry(r, "properties", "vars").get("value"));
        assertEquals("ctx.groovy", entry(r, "properties", "file").get("value"));
        assertEquals("Etc/UTC en_US", entry(r, "properties", "tz").get("value"));
        assertEquals("TITLE", entry(r, "properties", "upper").get("value"));
        assertEquals("null", entry(r, "properties", "key").get("value"));
        String console = String.valueOf(r.get("console"));
        assertTrue(console.contains("to the console"), console);
        assertEquals(!V2, console.contains("[log.logInfo] logged 2"), console);
        assertEquals(!V2, console.contains("[logger.logWarnings] careful"), console);
        if (!V2) {
            // A tenant's ScriptLogger has no info() (F58): the call fails as there.
            String bad = IMPORT + "def Message processData(Message message) {\n  log.info('x')\n  return message\n}";
            Map<String, Object> e = run(bad, in("", List.of(), List.of()), null);
            assertFalse(Json.bool(e, "ok", true));
            assertTrue(Json.write(e).contains("groovy.lang.MissingMethodException: No signature of method: "
                    + "com.sap.it.script.logging.impl.ScriptLogger.info()"), () -> Json.write(e));
        }
        assertTrue(Json.write(r).contains("keystore is empty"), () -> Json.write(r));
    }

    @Test
    void v1AttachmentsAreCamelAttachments() throws Exception {
        if (V2) {
            return;
        }
        // A tenant's 1.x message has the overloads with Camel 3's Attachment (F49); AttachmentWrapper is one.
        String s = IMPORT + "import org.apache.camel.attachment.DefaultAttachment\n"
                + "import org.apache.camel.attachment.Attachment\n"
                + "import com.sap.gateway.ip.core.customdev.util.AttachmentWrapper\n"
                + "import javax.activation.DataHandler\n"
                + "def Message processData(Message message) {\n"
                + "  def c = new DefaultAttachment(new DataHandler('camel', 'text/plain'))\n"
                + "  c.addHeader('X-A', '1')\n"
                + "  message.addAttachmentObject('c.txt', c)\n"
                + "  message.addAttachmentObject('w.txt', new AttachmentWrapper(new DataHandler('w', 'text/plain')))\n"
                + "  Map<String, Attachment> all = message.getAttachmentObjects()\n"
                + "  all.put('p.txt', new DefaultAttachment(new DataHandler('p', 'text/plain')))\n"
                + "  message.setProperty('names', all.keySet().join(','))\n"
                + "  message.setProperty('wrapped', message.getAttachmentWrapperObjects()['c.txt'].getHeader('x-a'))\n"
                + "  message.setProperty('isCamel', new AttachmentWrapper(new DataHandler('x', 'text/plain')) instanceof Attachment)\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("c.txt,w.txt,p.txt", entry(r, "properties", "names").get("value"));
        assertEquals(3, Json.arr(r, "attachments").size(), "a Camel attachment put into the map is kept as a wrapper");
        assertEquals("1", entry(r, "properties", "wrapped").get("value"));
        assertEquals("true", entry(r, "properties", "isCamel").get("value"));
    }

    /**
     * Names Groovy 4 no longer has (Groovy 3.0 and 4.0 release notes): on 1.x a hint per old name with the new one, also
     * for an import or a full name; on 2.x the compile error names the new one.
     */
    @Test
    void movedNamesImportedOrWrittenInFull() throws Exception {
        String s = IMPORT + "import groovy.util.XmlSlurper\nimport groovy.util.slurpersupport.GPathResult\n"
                + "def Message processData(Message message) {\n"
                + "  GPathResult r = new XmlSlurper().parseText('<a/>')\n"
                + "  message.setProperty('q', new groovy.xml.QName('urn:x', 'a').localPart)\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        String json = Json.write(r);
        if (V2) {
            assertFalse(Json.bool(r, "ok", true), json);
            assertTrue(json.contains("unable to resolve class groovy.util.XmlSlurper") && json.contains("(Groovy 4 has it as groovy.xml.XmlSlurper)"), json);
        } else {
            assertTrue(Json.bool(r, "ok", false), json);
            assertTrue(json.contains("groovy.util.XmlSlurper is gone in Groovy Script 2.x (Groovy 4), which has it as groovy.xml.XmlSlurper"), json);
            assertTrue(json.contains("which has it as groovy.xml.slurpersupport.GPathResult"), json);
            assertTrue(json.contains("groovy.xml.QName is gone in Groovy Script 2.x (Groovy 4), which has it as groovy.namespace.QName"), json);
            assertFalse(json.contains("a default import of Groovy 2.4"), "no second hint for an imported class: " + json);
        }
    }

    /** Another groovy.xml import does not hide XmlSlurper from groovy.util; a name that never existed gets no new name. */
    @Test
    void movedNameHintsLookAtEachClass() throws Exception {
        Map<String, Object> r = run(IMPORT + "import groovy.xml.QName\ndef Message processData(Message message) {\n"
                + "  message.setProperty('n', new XmlSlurper().parseText('<a/>').name())\n  return message\n}", in("", List.of(), List.of()), null);
        String json = Json.write(r);
        if (!V2) {
            assertTrue(json.contains("XmlSlurper is groovy.util.XmlSlurper here"), json);
            assertTrue(json.contains("groovy.xml.QName is gone"), json);
        }
        Map<String, Object> typo = run(IMPORT + "import groovy.util.slurpersupport.NodeChld\ndef processData(m) { m }",
                in("", List.of(), List.of()), null);
        assertFalse(Json.write(typo).contains("groovy.xml.slurpersupport.NodeChld"), () -> Json.write(typo));
    }

    /** A qualified name gets one hint, a name in a string none, each short name its own; GPathResult needs an import on 1.x. */
    @Test
    void movedClassHintsCountUsesNotText() throws Exception {
        String json = Json.write(run("def processData(m) {\n  def a = new groovy.util.XmlSlurper()\n"
                + "  m.setBody('groovy.util.XmlParser')\n  def b = new XmlSlurper(); def c = new XmlParser()\n  m\n}",
                in("", List.of(), List.of()), null));
        if (!V2) {
            assertEquals(1, json.split("groovy.util.XmlSlurper is gone", -1).length - 1, json);
            assertFalse(json.contains("groovy.util.XmlParser is gone"), "a string is no use: " + json);
            assertTrue(json.contains("XmlSlurper is groovy.util.XmlSlurper here"), json);
            assertTrue(json.contains("XmlParser is groovy.util.XmlParser here"), json);
        }
        // A GString's ${...} is code; an import in a block comment imports nothing.
        String gstring = Json.write(run("/*\nimport groovy.xml.XmlSlurper\n*/\ndef processData(m) {\n"
                + "  m.setBody(\"${new XmlSlurper().getClass().name}\")\n  m\n}", in("", List.of(), List.of()), null));
        if (!V2) {
            assertTrue(gstring.contains("XmlSlurper is groovy.util.XmlSlurper here"), gstring);
        }
        // A string or comment inside ${...} is text again.
        String inner = Json.write(run("def processData(m) {\n  m.setBody(\"${'groovy.util.XmlSlurper'}\")\n"
                + "  m.setBody(\"${1 /* groovy.util.XmlParser */}\")\n  m\n}", in("", List.of(), List.of()), null));
        assertFalse(inner.contains("is gone in Groovy Script 2.x"), inner);
        String gpath = Json.write(run("def processData(m) { groovy.util.slurpersupport.GPathResult x = null\n"
                + "  GPathResult y = null; m }", in("", List.of(), List.of()), null));
        assertFalse(gpath.contains("GPathResult here, a default import"), gpath);
        if (!V2) {
            assertTrue(gpath.contains("add 'import groovy.util.slurpersupport.GPathResult'"), gpath);
        }
    }

    /** The lint hints of a run as "severity line: message"; the script may fail to compile, the hints come first. */
    @SuppressWarnings("unchecked")
    private static List<String> hints(String script) throws Exception {
        return ((List<Object>) run(script, in("", List.of(), List.of()), null).get("diagnostics")).stream()
                .map(o -> (Map<String, Object>) Json.parse(Json.write(o))).filter(d -> "lint".equals(d.get("code")))
                .map(d -> d.get("severity") + " " + d.get("line") + ": " + d.get("message")).toList();
    }

    private static List<String> starting(List<String> hints, String start) {
        return hints.stream().filter(h -> h.contains(start)).toList();
    }

    /** SAP's upgrade readiness guidelines (F71): the class groups and calls they name, once each, on 1.x and 2.x. */
    @Test
    void upgradeReadinessNamesUnsupportedClassesAndCalls() throws Exception {
        List<String> h = hints("import groovy.sql.Sql\nimport org.apache.camel.Exchange\ndef processData(m) {\n"
                + "  Sql a = null; Exchange e = null\n  def b = groovy.sql.Sql\n  net.sf.saxon.s9api.Processor p\n"
                + "  if (!m) { System.exit(1) }\n  if (!m) { System . getProperty('x'); System.getenv('y'); System.getProperty('z') }\n"
                + "  if (!m) { TimeZone.setDefault(null) }\n  m\n}");
        assertEquals(1, starting(h, "warning 1: groovy.sql: ").size(), h::toString);
        assertEquals(1, h.stream().filter(x -> x.contains("groovy.sql")).count(), h::toString);
        assertEquals(1, starting(h, "warning 6: net.sf.saxon: ").size(), h::toString);
        assertEquals(1, starting(h, "info 2: org.apache.camel: ").size(), h::toString);
        assertEquals(1, starting(h, "warning 7: System.exit(): ").size(), h::toString);
        assertEquals(1, starting(h, "System.getProperty(): ").size(), h::toString);
        assertEquals(1, starting(h, "warning 8: System.getenv(): ").size(), h::toString);
        assertEquals(1, starting(h, "warning 9: TimeZone.setDefault(): ").size(), h::toString);
        // Text is no use, nor is a class whose name only ends like one.
        List<String> none = hints("// org.quartz.Job, System.exit(0)\ndef processData(m) {\n  m.setBody('org.quartz.Job System.exit(0) println')\n"
                + "  def x = my.org.quartz.Job\n  m\n}");
        assertEquals(List.of(), none);
    }

    @Test
    void consoleOutputAndResourcePathsAreHinted() throws Exception {
        assertEquals(1, starting(hints("def processData(m) {\n  println 'a'\n  println('b')\n  m\n}"), "info 2: println: ").size());
        assertEquals(1, starting(hints("def processData(m) {\n  System.out.println('a')\n  m\n}"), "info 2: System.out.println: ").size());
        // Another object's println, a variable of that name and a function of the script's own are not the console.
        assertEquals(List.of(), hints("def println(x) { }\ndef processData(m) {\n  def w = new StringWriter()\n"
                + "  new PrintWriter(w).println('a')\n  def print = 1\n  m.setBody([print: 2].toString())\n  m\n}"));
        assertEquals(1, starting(hints("// src/main/resources\ndef processData(m) {\n  def p = 'src/main/resources/xsd/a.xsd'\n  m\n}"),
                "info 3: src/main/resources: ").size());
        assertEquals(List.of(), hints("// src/main/resources\ndef processData(m) { m }"));
        assertEquals(List.of(), hints("def processData(m) {\n  def f = 'C:/work/app/src/main/resources/a.xsd'\n  m\n}"));
    }

    @Test
    void unusedImportsAreHintedOnce() throws Exception {
        List<String> h = hints("import java.util.HashMap;\nimport java.util.regex.Pattern\nimport java.util.regex.Pattern\n"
                + "import java.time.LocalDate as Day\nimport java.util.UUID\n"
                + "def processData(m) {\n  Pattern p = null // HashMap\n  m.setBody('UUID')\n  m\n}");
        assertEquals(1, h.size(), h::toString);
        assertTrue(h.get(0).startsWith("info 1: Unused imports: java.util.HashMap (line 1), java.util.regex.Pattern (line 3, repeated), "
                + "java.time.LocalDate as Day (line 4), java.util.UUID (line 5). "), h::toString);
        // Used in an annotation, a GString (with and without braces), a cast, after a slashy string, or as a property of a static getter.
        assertEquals(List.of(), hints("import groovy.transform.Field; import java.util.regex.Pattern\nimport java.time.LocalDate as Day\n"
                + "import static java.lang.Math.PI\nimport static java.lang.Integer.MAX_VALUE\nimport static java.util.Locale.getDefault\n"
                + "import java.util.UUID\n@Field int n = 1\ndef processData(m) {\n  m.setBody(\"$PI ${MAX_VALUE} ${default}\".toString())\n"
                + "  def u = m.toString() =~ /https?:\\/\\/it's/; Day d = null\n  def q = 'a'.replaceAll(/\\/\\/ \"/, ''); UUID w = null\n"
                + "  def x = (Pattern) null; def y = 6 / 2 / 1\n  m\n}".replace("${default}", "")));
    }

    /** default before a case: Groovy 3 and later refuse it, so 1.x hints; strings, comments and nested brackets do not count. */
    @Test
    void aDefaultBeforeACaseIsFound() throws Exception {
        assertEquals(List.of(2), ScriptRunner.defaultBeforeCase("switch (x) {\n  default: y = 1; break\n  case 1: y = 2\n}"));
        assertEquals(List.of(), ScriptRunner.defaultBeforeCase("switch (x) {\n  case 1: y = 2; break\n  default: y = 1\n}"));
        assertEquals(List.of(), ScriptRunner.defaultBeforeCase("switch (x) {\n  case 1: m = [default: 1]; s = 'default: case 2'\n"
                + "  // default: then case\n  default: y = 1\n}"));
        // A nested switch is judged on its own.
        assertEquals(List.of(3), ScriptRunner.defaultBeforeCase("switch (a) {\n  case 1:\n    switch (b) { default: x = 1; case 2: x = 2 }\n"
                + "  default: y = 1\n}"));
        Map<String, Object> r = run(IMPORT + "def Message processData(Message message) {\n  switch (1) {\n    default: break\n"
                + "    case 1: break\n  }\n  return message\n}", in("", List.of(), List.of()), null);
        String json = Json.write(r);
        if (V2) {
            assertTrue(json.contains("a default branch must only appear as the last branch"), json);
        } else {
            assertTrue(Json.bool(r, "ok", false), json);
            assertTrue(json.contains("A switch's default is not its last branch"), json);
        }
    }

    @Test
    void migrationHintsBetweenScriptVersions() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def x = new XmlSlurper().parseText('<a/>')\n"
                + "  return message\n}";
        Map<String, Object> r = run(s, in("", List.of(), List.of()), null);
        String json = Json.write(r);
        if (V2) {
            assertFalse(Json.bool(r, "ok", true));
            assertTrue(json.contains("add 'import groovy.xml.XmlSlurper'"), json);
        } else {
            assertTrue(Json.bool(r, "ok", false), json);
            assertTrue(json.contains("has it only in groovy.xml: when you upgrade the step, add 'import groovy.xml.XmlSlurper'"), json);
        }
        if (V2) {
            String v1Only = IMPORT + "def Message processData(Message message) {\n"
                    + "  message.getAttachmentWrapperObjects()\n"
                    + "  return message\n}";
            Map<String, Object> e = run(v1Only, in("", List.of(), List.of()), null);
            String ej = Json.write(e);
            assertFalse(Json.bool(e, "ok", true));
            assertTrue(ej.contains("not of the v2 Message"), ej);
            assertTrue(ej.contains("Script API v1 Message only"), ej);

            String ext = IMPORT + "import com.sap.it.script.v2.api.extensions.ExchangeExtensionFunctions\n"
                    + "import com.sap.it.script.v2.api.extensions.ProcessDirectService\n"
                    + "def Message processData(Message message) {\n"
                    + "  def f = message.getExtensionFunctions(ExchangeExtensionFunctions)\n"
                    + "  message.setProperty('created', f.getCreated() > 0)\n"
                    + "  message.setProperty('h', message.getHeader('missing', 'dflt'))\n"
                    + "  message.getExtensionFunctions(ProcessDirectService).invokeProcessDirect('/x', null)\n"
                    + "  return message\n}";
            Map<String, Object> x = run(ext, in("", List.of(), List.of()), null);
            assertTrue(Json.write(x).contains("UnsupportedInSimulator: ProcessDirectService"), () -> Json.write(x));

        }
    }

    @Test
    void exchangeAndProcessDirectOfAV2Script() throws Exception {
        if (!V2) {
            return;
        }
        String script = IMPORT + "import com.sap.it.script.v2.api.extensions.ProcessDirectService\n"
                + "import com.sap.it.script.v2.api.exceptions.ProcessDirectInvocationException\n"
                + "def Message processData(Message message) {\n"
                + "  message.setHeader('flow', message.exchange.context.name)\n"
                + "  try {\n"
                + "    def answer = message.getExtensionFunctions(ProcessDirectService)\n"
                + "        .invokeProcessDirect('/echo', new ByteArrayInputStream('ping'.bytes))\n"
                + "    message.setBody(answer.content.getText('UTF-8'))\n"
                + "  } catch (ProcessDirectInvocationException e) {\n"
                + "    message.setHeader('failed', e.message)\n"
                + "  }\n"
                + "  return message\n}";
        String ok = runSimulated(script, "Order_Sync", List.of(Map.of("address", "/echo", "body", "pong")));
        assertTrue(ok.contains("Order_Sync") && ok.contains("pong") && ok.contains("processDirectCalls")
                && ok.contains("ping"), ok);
        String failed = runSimulated(script, "Order_Sync", List.of(Map.of("address", "/echo", "error", "boom")));
        assertTrue(failed.contains("\"failed\"") && failed.contains("boom"), failed);
        String unanswered = runSimulated(script, "Order_Sync", List.of());
        assertTrue(unanswered.contains("UnsupportedInSimulator: ProcessDirectService.invokeProcessDirect(/echo)"), unanswered);
        String noId = runSimulated(script, null, List.of(Map.of("address", "/echo", "body", "pong")));
        assertTrue(noId.contains("SimulatedIFlow") && noId.contains("A tenant returns the iFlow's technical id"), noId);
        assertFalse(ok.contains("A tenant returns the iFlow's technical id"), ok);
        Exception headers = assertThrows(Exception.class, () -> runSimulated(script, "Order_Sync",
                List.of(Map.of("address", "/echo", "headers", Map.of()))));
        assertTrue(headers.getMessage().contains("processDirect takes address, body and error, not 'headers'"),
                headers.getMessage());
        for (Object bad : List.of("/echo", Map.of("body", "no address"))) {
            Exception e = assertThrows(Exception.class, () -> runSimulatedRaw(script, List.of(bad)));
            assertTrue(e.getMessage().contains("processDirect is a list of"), e.getMessage());
        }
        String other = runSimulated(IMPORT + "def Message processData(Message message) {\n"
                + "  message.exchange.pattern\n  return message\n}", "Order_Sync", List.of());
        assertTrue(other.contains("UnsupportedInSimulator: message.exchange.pattern"), other);
    }

    private static void runSimulatedRaw(String script, List<Object> answers) throws Exception {
        run(script, in("", List.of(), List.of()), Map.of("processDirect", answers));
    }

    private static String runSimulated(String script, String iflowId, List<Map<String, Object>> answers) throws Exception {
        Map<String, Object> extra = new java.util.LinkedHashMap<>();
        if (iflowId != null) {
            extra.put("iflowId", iflowId);
        }
        extra.put("processDirect", answers);
        return Json.write(run(script, in("", List.of(), List.of()), extra));
    }

    @Test
    void jsonSlurperOnAStringIsHinted() throws Exception {
        String head = IMPORT + "import groovy.json.JsonSlurper\ndef Message processData(Message message) {\n";
        for (String read : List.of("parseText(message.getBody(String))", "parse(message.getBody(java.lang.String).bytes)")) {
            Map<String, Object> r = run(head + "  new JsonSlurper()." + read + "\n  return message\n}",
                    in("{}", List.of(), List.of()), null);
            assertTrue(Json.write(r).contains("JsonSlurper reads the body as a String"), () -> Json.write(r));
        }
        Map<String, Object> stream = run(head + "  new JsonSlurper().parse(message.getBody(java.io.Reader))\n"
                + "  return message\n}", in("{}", List.of(), List.of()), null);
        assertFalse(Json.write(stream).contains("JsonSlurper reads the body"), () -> Json.write(stream));
    }

    @Test
    void inputAttachments() throws Exception {
        String s = IMPORT + "def Message processData(Message message) {\n"
                + "  def a = message.getAttachments()\n"
                + "  message.setProperty('names', a.keySet().join(','))\n"
                + "  message.setProperty('text', a['note.txt'].getContent().text)\n"
                + "  message.setProperty('type', a['logo.bin'].getContentType())\n"
                + "  message.setProperty('size', message.getAttachmentsSize())\n"
                + "  return message\n}";
        Map<String, Object> input = in("", List.of(), List.of());
        input.put("attachments", List.of(
                Json.o().with("name", "note.txt").with("contentType", "text/plain").with("text", "hallo"),
                Json.o().with("name", "logo.bin").with("contentType", "image/png").with("base64", "AAEC")));
        Map<String, Object> r = run(s, input, null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("note.txt,logo.bin", entry(r, "properties", "names").get("value"));
        assertEquals("hallo", entry(r, "properties", "text").get("value"));
        assertEquals("image/png", entry(r, "properties", "type").get("value"));
        assertEquals("8", entry(r, "properties", "size").get("value"));
    }

    /** Another Java than a tenant's 21 is named in a warning; the test JVM may be either. */
    @Test
    void anotherJavaThanATenantsIsNamed() {
        assertEquals(null, ScriptRunner.javaVersion(21));
        assertTrue(ScriptRunner.javaVersion(25).getMessage().contains("Java 25"));
    }

    /** A property with the value null: Camel keeps none (Exchange.setProperty removes it), so it is left out with a warning. */
    @Test
    void aNullPropertyIsLeftOutAsCamelDoes() throws Exception {
        Map<String, Object> r = run("def processData(m) { m.setProperty('seen', String.valueOf(m.getProperties().containsKey('gone'))); m }",
                in("x", List.of(), List.of(hv("gone", "", "null"), hv("kept", "1", "String"))), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("false", entry(r, "properties", "seen").get("value"));
        assertEquals("1", entry(r, "properties", "kept").get("value"));
        assertTrue(Json.write(r).contains("Properties with the value null are left out: gone."), () -> Json.write(r));
    }

    /** A lookup that matches rows with different values returns the first and says so: never silently. */
    @Test
    void anAmbiguousValueMappingLookupWarns() throws Exception {
        java.util.function.Function<String, Map<String, Object>> row = target -> Json.o().with("sourceAgency", "S4")
                .with("sourceIdentifier", "Plant").with("sourceValue", "1000").with("targetAgency", "Shop")
                .with("targetIdentifier", "Warehouse").with("targetValue", target);
        String s = "import com.sap.it.api.ITApiFactory\nimport com.sap.it.api.mapping.ValueMappingApi\n"
                + "def processData(m) { m.setProperty('wh', ITApiFactory.getApi(ValueMappingApi.class, null)"
                + ".getMappedValue('S4', 'Plant', '1000', 'Shop', 'Warehouse')); m }";
        Map<String, Object> r = run(s, in("", List.of(), List.of()),
                Json.o().with("platform", Json.o().with("valueMappings", List.of(row.apply("WH-A"), row.apply("WH-B")))));
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("WH-A", entry(r, "properties", "wh").get("value"));
        assertTrue(Json.write(r).contains("matches 2 rows of platform/value-mappings.json with different values (WH-A, WH-B)"),
                () -> Json.write(r));
        Map<String, Object> same = run(s, in("", List.of(), List.of()),
                Json.o().with("platform", Json.o().with("valueMappings", List.of(row.apply("WH-A"), row.apply("WH-A")))));
        assertFalse(Json.write(same).contains("matches 2 rows"), "the same value twice is no ambiguity");
    }

    /** setProperties with the map getProperties returned (the exchange's own): its entries stay, the new one is added. */
    @Test
    void setPropertiesWithTheExchangesOwnMapKeepsItsEntries() throws Exception {
        Map<String, Object> r = run("def processData(m) { def p = m.getProperties(); p.put('added', 'x'); m.setProperties(p); m }",
                in("x", List.of(), List.of(hv("kept", "1", "String"))), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("1", entry(r, "properties", "kept").get("value"), () -> Json.write(r));
        assertEquals("x", entry(r, "properties", "added").get("value"), () -> Json.write(r));
    }

    /** setProperties with a null value leaves that entry out, as setProperty(name, null) does, instead of throwing an NPE. */
    @Test
    void setPropertiesLeavesANullValueOut() throws Exception {
        Map<String, Object> r = run("def processData(m) { m.setProperties([a: '1', gone: null]); m }",
                in("x", List.of(), List.of(hv("old", "1", "String"))), null);
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals("1", entry(r, "properties", "a").get("value"));
        assertNull(entry(r, "properties", "gone"));
        assertNull(entry(r, "properties", "old"), "setProperties replaces the properties");
    }

    /**
     * An InputStream body is Camel's InputStreamCache, as behind a tenant's HTTPS sender (F49), and is reset after
     * the step as Camel's stream caching does: a script that only reads it passes the whole body on.
     */
    @Test
    void aStreamBodyReadByTheScriptIsPassedOnWhole() throws Exception {
        Map<String, Object> r = run("def processData(m) { m.setProperty('read', m.getBody(java.io.InputStream).text); m }",
                Json.o().with("body", "{\"type\":\"a\"}"), Json.o().with("options", Json.o().with("bodyType", "InputStream")));
        Map<?, ?> out = (Map<?, ?>) r.get("output");
        assertEquals("{\"type\":\"a\"}", out.get("body"), Json.write(r));
        assertEquals("org.apache.camel.converter.stream.InputStreamCache", out.get("bodyType"), Json.write(r));
        assertEquals("{\"type\":\"a\"}", entry(r, "properties", "read").get("value"));
    }

    /** A body with a declared encoding reaches a script's stream in that encoding (review 2026-11-10). */
    @Test
    void bodyWithADeclaredEncodingAsStream() throws Exception {
        String body = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><a>Müller</a>";
        Map<String, Object> r = run("def processData(m) { m.setBody(new " + (V2 ? "groovy.xml" : "groovy.util") + ".XmlSlurper().parse(m.getBody(java.io.InputStream)).text()); m }",
                Json.o().with("body", body), Json.o().with("options", Json.o().with("bodyType", "InputStream")));
        assertEquals("Müller", ((Map<?, ?>) r.get("output")).get("body"), Json.write(r));
    }

    /** A binary body (an Encoder's GZIP result) reaches the script as its bytes, not as garbled text. */
    @Test
    void aBodyThatIsNoTextReachesTheScriptAsBytes() throws Exception {
        byte[] gzip = {0x1f, (byte) 0x8b, 8, 0, 0, 0, 0, 0, 0, (byte) 0xff, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        String b64 = java.util.Base64.getEncoder().encodeToString(gzip);
        Map<String, Object> r = run("def processData(m) { def b = m.getBody(byte[]); "
                + "m.setProperty('cls', m.getBody().getClass().getName()); m.setBody(b.encodeBase64().toString()); m }",
                Json.o().with("bodyBase64", b64), Json.o());
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        assertEquals(b64, ((Map<?, ?>) r.get("output")).get("body"), Json.write(r));
        assertEquals("[B", entry(r, "properties", "cls").get("value"));
        assertTrue(Json.write(r).contains("no text (20 bytes)"), Json.write(r));
        // Bytes that are no text as the script's result: shown as text, with a warning.
        Map<String, Object> out = run("def processData(m) { m.setBody(m.getBody(byte[])); m }", Json.o().with("bodyBase64", b64), Json.o());
        assertTrue(Json.write(out).contains("UnsupportedInSimulator: the output body is no text"), Json.write(out));
        // UTF-16 with a little-endian byte order mark is text, though Java would encode it big-endian.
        Map<String, Object> utf16 = run("def processData(m) { m.setBody([0xFF, 0xFE, 0x3C, 0, 0x61, 0, 0x2F, 0, 0x3E, 0] as byte[]); m }",
                Json.o().with("body", "x"), Json.o());
        assertEquals("<a/>", ((Map<?, ?>) utf16.get("output")).get("body"), Json.write(utf16));
        assertFalse(Json.write(utf16).contains("no text"), Json.write(utf16));
    }

    /** A script or attachment path that is a link out of the project is refused, as file.read refuses it. */
    @Test
    void scriptPathThroughALinkOutOfTheProjectIsRefused(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tmp) throws Exception {
        java.nio.file.Path project = java.nio.file.Files.createDirectories(tmp.resolve("project"));
        java.nio.file.Path outside = java.nio.file.Files.writeString(tmp.resolve("outside.groovy"), "def processData(m) { m }");
        try {
            java.nio.file.Files.createSymbolicLink(project.resolve("link.groovy"), outside);
        } catch (java.io.IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "no symbolic links here");
        }
        Exception e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> ENGINE.call("groovy.run",
                Json.o().with("script", Json.o().with("path", "link.groovy")).with("baseDir", project.toString()).with("input", Json.o())));
        assertTrue(e.getMessage().contains("symbolic link"), e.getMessage());
    }

    /** A script and a platform file may start with a byte order mark; the message body keeps its own. */
    @Test
    void aByteOrderMarkIsNotPartOfAScriptOrPlatformFile(@TempDir Path tmp) throws Exception {
        String s = "\uFEFF" + IMPORT + "import com.sap.it.api.ITApiFactory\nimport com.sap.it.api.mapping.ValueMappingApi\n"
                + "def Message processData(Message message) {\n"
                + "  def v = ITApiFactory.getService(ValueMappingApi.class, null).getMappedValue('A', 'I', '1', 'B', 'J')\n"
                + "  message.setHeader('v', v)\n  message.setHeader('n', message.getBody(String.class).length())\n  return message\n}\n";
        Files.createDirectories(tmp.resolve("platform"));
        Files.writeString(tmp.resolve("platform/value-mappings.json"), "\uFEFF[{\"sourceAgency\":\"A\",\"sourceIdentifier\":\"I\","
                + "\"sourceValue\":\"1\",\"targetAgency\":\"B\",\"targetIdentifier\":\"J\",\"targetValue\":\"one\"}]");
        Files.writeString(tmp.resolve("s.groovy"), s);
        for (Map<String, Object> script : List.of(Json.o().with("content", s).with("path", "s.groovy"), Json.o().with("path", "s.groovy"))) {
            Map<String, Object> r = (Map<String, Object>) ENGINE.call("groovy.run", Json.o().with("script", script)
                    .with("baseDir", tmp.toString()).with("input", in("\uFEFFx", List.of(), List.of())));
            assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
            assertEquals("one", entry(r, "headers", "v").get("value"));
            assertEquals("2", String.valueOf(entry(r, "headers", "n").get("value")));
        }
    }
}
