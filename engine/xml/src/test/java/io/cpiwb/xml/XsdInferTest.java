package io.cpiwb.xml;

import io.cpiwb.core.Json;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings("unchecked")
class XsdInferTest {

    private static Map<String, Object> infer(String... samples) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < samples.length; i++) {
            names.add("Sample " + (i + 1));
        }
        return new XsdInfer().run(List.of(samples), names);
    }

    private static String schema(Map<String, Object> r) {
        assertTrue(Json.bool(r, "ok", false), () -> Json.write(r));
        return (String) r.get("schema");
    }

    private static String messages(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder();
        for (Object d : Json.arr(r, "diagnostics")) {
            sb.append(((Map<String, Object>) d).get("severity")).append(": ").append(((Map<String, Object>) d).get("message")).append('\n');
        }
        return sb.toString();
    }

    @Test
    void occurrencesAttributesAndTypesFromTwoSamples() {
        String s = schema(infer(
                "<Order id='1' paid='true'><No>00123</No><Qty>5</Qty><Price>1.50</Price><Date>2026-12-21</Date>"
                        + "<At>2026-12-21T10:00:00Z</At><Item>a</Item><Item>b</Item><Note>x</Note></Order>",
                "<Order id='2'><No>00124</No><Qty>7</Qty><Price>2</Price><Date>2026-12-22</Date>"
                        + "<At>2026-12-22T10:00:00</At><Item>c</Item></Order>"));
        assertTrue(s.contains("<xs:element name=\"No\" type=\"xs:string\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"Qty\" type=\"xs:integer\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"Price\" type=\"xs:decimal\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"Date\" type=\"xs:date\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"At\" type=\"xs:dateTime\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"Item\" maxOccurs=\"unbounded\" type=\"xs:string\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"Note\" minOccurs=\"0\" type=\"xs:string\"/>"), s);
        assertTrue(s.contains("<xs:attribute name=\"id\" type=\"xs:integer\" use=\"required\"/>"), s);
        assertTrue(s.contains("<xs:attribute name=\"paid\" type=\"xs:boolean\"/>"), s);
        assertTrue(s.indexOf("\"No\"") < s.indexOf("\"Qty\"") && s.indexOf("\"Item\"") < s.indexOf("\"Note\""), s);
    }

    @Test
    void oneSampleWarnsThatEverythingIsRequired() {
        Map<String, Object> r = infer("<a><b/></a>");
        schema(r);
        assertTrue(messages(r).contains("warning: From one sample"), messages(r));
    }

    @Test
    void namespacedRootWithUnqualifiedChildren() {
        String s = schema(infer("<ns0:MT_Order xmlns:ns0='urn:x'><Head><Id>1</Id></Head></ns0:MT_Order>"));
        assertTrue(s.contains("targetNamespace=\"urn:x\""), s);
        assertFalse(s.contains("elementFormDefault"), s);
    }

    @Test
    void qualifiedChildren() {
        String s = schema(infer("<Order xmlns='urn:x'><Id>1</Id></Order>"));
        assertTrue(s.contains("targetNamespace=\"urn:x\" elementFormDefault=\"qualified\""), s);
    }

    @Test
    void contradictingOrderBecomesAChoice() {
        Map<String, Object> r = infer("<a><b/><c/></a>", "<a><c/><b/></a>");
        assertTrue(schema(r).contains("<xs:choice minOccurs=\"0\" maxOccurs=\"unbounded\">"), schema(r));
        assertTrue(messages(r).contains("different orders"), messages(r));
        assertTrue(schema(infer("<a><b/><c/><b/></a>")).contains("<xs:choice"));
    }

    @Test
    void orderMergedAcrossSamples() {
        String s = schema(infer("<a><b/><d/></a>", "<a><b/><c/><d/></a>"));
        assertTrue(s.indexOf("\"b\"") < s.indexOf("\"c\"") && s.indexOf("\"c\"") < s.indexOf("\"d\""), s);
    }

    @Test
    void mixedContentAndTextWithAttributes() {
        String s = schema(infer("<p>Hi <b>you</b>!<n unit='kg'>5</n></p>"));
        assertTrue(s.contains("<xs:complexType mixed=\"true\">"), s);
        assertTrue(s.contains("<xs:extension base=\"xs:integer\">"), s);
    }

    @Test
    void nilAndForeignAttributes() {
        Map<String, Object> r = infer("<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xml:lang='de'><b xsi:nil='true'/></a>");
        String s = schema(r);
        assertTrue(s.contains("<xs:element name=\"b\" nillable=\"true\""), s);
        assertTrue(s.contains("<xs:anyAttribute namespace=\"http://www.w3.org/XML/1998/namespace\" processContents=\"skip\"/>"), s);
        assertTrue(messages(r).contains("xml:lang"), messages(r));
    }

    @Test
    void refusesWhatOneSchemaCannotSay() {
        assertTrue(messages(infer("<a xmlns='urn:x'/>", "<a/>")).contains("different namespaces"));
        assertTrue(messages(infer("<a xmlns='urn:x'><b xmlns='urn:y'/></a>")).contains("another namespace"));
        Map<String, Object> dtd = infer("<!DOCTYPE a [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><a>&x;</a>");
        assertFalse(Json.bool(dtd, "ok", true));
        assertTrue(messages(dtd).contains("Sample 1 is not well-formed XML"), messages(dtd));
        assertFalse(Json.bool(infer(), "ok", true));
        assertEquals(null, infer("<a").get("schema"));
    }

    @Test
    void engineReadsProjectFilesAndFolders(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("inputs/orders"));
        Files.writeString(dir.resolve("inputs/orders/1.xml"), "<a><b>1</b></a>");
        Files.writeString(dir.resolve("inputs/orders/2.xml"), "<a><b>2</b><c/></a>");
        Files.writeString(dir.resolve("inputs/orders/notes.txt"), "not a sample");
        XmlEngine engine = new XmlEngine();
        engine.call("project.open", Json.o().with("dir", dir.toString()));
        Map<String, Object> r = (Map<String, Object>) engine.call("xsd.infer", Json.o()
                .with("samples", List.of("<a><b>3</b></a>")).with("paths", List.of("inputs/orders")));
        assertEquals(3L, ((Number) r.get("samples")).longValue(), () -> Json.write(r));
        assertTrue(schema(r).contains("<xs:element name=\"c\" minOccurs=\"0\" type=\"xs:string\"/>"), schema(r));
        Map<String, Object> bad = (Map<String, Object>) engine.call("xsd.infer", Json.o()
                .with("paths", List.of("inputs/orders/notes.txt")));
        assertTrue(messages(bad).contains("inputs/orders/notes.txt is not well-formed XML"), messages(bad));
        assertThrows(IllegalArgumentException.class, () -> engine.call("xsd.infer", Json.o().with("paths", List.of("../x.xml"))));
    }

    /** A nil element has no content: it neither turns a number into a string nor makes the children optional. */
    @Test
    void nilSaysNothingAboutTheContent() {
        String xsi = " xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'";
        String s = schema(infer("<a><n>5</n><c><d>x</d></c></a>", "<a" + xsi + "><n xsi:nil='true'/><c xsi:nil='1'/></a>"));
        assertTrue(s.contains("<xs:element name=\"n\" nillable=\"true\" type=\"xs:integer\"/>"), s);
        assertTrue(s.contains("<xs:element name=\"d\" type=\"xs:string\"/>"), s);
    }

    @Test
    void attributesInTheSchemasOwnNamespaceAreAccepted() {
        schema(infer("<p:a xmlns:p='urn:x' xmlns:q='urn:q' p:id='1' q:id='2'/>"));
        schema(infer("<a xmlns:q='urn:q' q:id='2'/>"));
    }

    @Test
    void valuesXmlSchemaDoesNotTakeStayStrings() {
        schema(infer("<a><d>0000-01-01</d><t>0000-01-01T00:00:00</t><u>2026-02-30</u><v>\u2003</v></a>"));
        schema(infer("<a>\u2003<b/></a>"));
    }

    /** Schema locations in a sample are hints: nothing is loaded, or the draft's check would report the missing file. */
    @Test
    void schemaLocationsAreNotLoaded(@TempDir Path dir) throws Exception {
        Path xsd = dir.resolve("other.xsd");
        Files.writeString(xsd, "not a schema");
        schema(infer("<a xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='" + xsd.toUri() + "'/>"));
    }

    /**
     * Many wide rows of the same shape (a table export) stay fast. Compared with as many elements in narrow rows, not
     * with a time limit, as CI runners differ in speed: 2 to 5 times as long, 20 and more if each row's order is compared.
     */
    @Test
    void manyWideRows() {
        long narrow = inferTable(10, 30_000);
        long wide = inferTable(1_000, 300);
        assertTrue(wide < 10 * narrow, "wide rows: " + wide / 1_000_000 + " ms, narrow rows: " + narrow / 1_000_000 + " ms");
    }

    private static long inferTable(int columns, int rows) {
        StringBuilder row = new StringBuilder("<r>");
        for (int i = 0; i < columns; i++) {
            row.append("<f").append(i).append("/>");
        }
        row.append("</r>");
        String xml = "<t>" + row.toString().repeat(rows) + "</t>";
        long start = System.nanoTime();
        schema(infer(xml));
        return System.nanoTime() - start;
    }

    /** The open document is often also in the chosen folder: one sample, not two. */
    @Test
    void theSameSampleTwiceIsOne(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("1.xml"), "<a><b/></a>");
        XmlEngine engine = new XmlEngine();
        engine.call("project.open", Json.o().with("dir", dir.toString()));
        Map<String, Object> r = (Map<String, Object>) engine.call("xsd.infer", Json.o()
                .with("samples", List.of("<a><b/></a>")).with("paths", List.of("1.xml")));
        assertEquals(1L, ((Number) r.get("samples")).longValue());
        assertTrue(messages(r).contains("From one sample"), messages(r));
    }

    /** Whatever the shape, the draft accepts its samples. */
    @Test
    void randomSamplesAreAccepted() {
        java.util.Random rnd = new java.util.Random(7);
        for (int i = 0; i < 400; i++) {
            schema(infer(random(rnd, "a", 0), random(rnd, "a", 0), random(rnd, "a", 0)));
        }
    }

    private static String random(java.util.Random rnd, String name, int depth) {
        String[] texts = {"", " ", "1", "007", "1.5", "true", "2026-01-01", "x", "2026-01-01T00:00:00Z"};
        StringBuilder sb = new StringBuilder("<").append(name);
        if (rnd.nextInt(3) == 0) {
            sb.append(" k='").append(texts[rnd.nextInt(texts.length)]).append("'");
        }
        sb.append('>').append(texts[rnd.nextInt(texts.length)]);
        for (int i = depth > 2 ? 0 : rnd.nextInt(4); i > 0; i--) {
            sb.append(random(rnd, String.valueOf((char) ('a' + rnd.nextInt(3))), depth + 1));
        }
        return sb.append("</").append(name).append('>').toString();
    }
}
