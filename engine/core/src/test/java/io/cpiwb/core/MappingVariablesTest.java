package io.cpiwb.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The headers and properties a Message Mapping step reads and sets, over synthetic mappings in the form of plan F72. */
@SuppressWarnings("unchecked")
class MappingVariablesTest {

    @TempDir
    Path project;
    private Path resources;

    @BeforeEach
    void iflow() throws Exception {
        resources = project.resolve("iflows/Flow/src/main/resources");
        Files.createDirectories(resources.resolve("scenarioflows/integrationflow"));
        Files.createDirectories(resources.resolve("mapping"));
        Files.createDirectories(resources.resolve("script"));
        Files.writeString(resources.resolve("scenarioflows/integrationflow/Flow.iflw"), """
                <bpmn2:definitions xmlns:bpmn2="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:ifl="http:///com.sap.ifl.model/Ifl.xsd">
                <bpmn2:process id="P"><bpmn2:callActivity id="M1" name="Map order"><bpmn2:extensionElements>
                <ifl:property><key>activityType</key><value>Mapping</value></ifl:property>
                <ifl:property><key>mappinguri</key><value>dir://mmap/src/main/resources/mapping/MM_Order.mmap</value></ifl:property>
                </bpmn2:extensionElements></bpmn2:callActivity></bpmn2:process></bpmn2:definitions>""");
    }

    private static String constant(String value) {
        return "<brick type='Func' fns='dflt' fname='const'>" + (value == null ? "" : "<bindings><param name='value'><value>"
                + value + "</value></param></bindings>") + "</brick>";
    }

    /** A target field that takes a function's result; the first input has no pin, as in SAP's exports. */
    private static String field(String library, String function, String... inputs) {
        StringBuilder s = new StringBuilder("<brick type='Dst' gid='0' path='/Out/F'><viewData x='1' y='1'/><arg><brick type='Func' fns='"
                + library + "' fname='" + function + "'><viewData x='1' y='1'/>");
        for (int i = 0; i < inputs.length; i++) {
            s.append(i == 0 ? "<arg>" : "<arg pin='" + i + "'>").append(inputs[i]).append("</arg>");
        }
        return s + "</brick></arg></brick>";
    }

    private static String transformation(String fields) {
        return "<mappingtool version='XI7.1'><project><transformation>" + fields + "</transformation></project></mappingtool>";
    }

    private void mapping(String metadata, String... libraries) throws Exception {
        StringBuilder s = new StringBuilder("<xiObj xmlns='urn:sap-com:xi'><generic><lnks>");
        for (String l : libraries) {
            s.append("<lnkRole role='UsedFuncLib'><lnk><key typeID='gsh'><elem>").append(l)
                    .append("</elem><elem>src/main/resources/script</elem></key></lnk></lnkRole>");
        }
        s.append("</lnks></generic><content><tr:XiTrafo xmlns:tr='urn:sap-com:xi:mapping:xitrafo'><tr:MetaData>")
                .append(metadata).append("</tr:MetaData></tr:XiTrafo></content></xiObj>");
        Files.writeString(resources.resolve("mapping/MM_Order.mmap"), s);
    }

    private void script(String name, String text) throws Exception {
        Files.writeString(resources.resolve("script/" + name), text);
    }

    private Map<String, Object> flow() throws Exception {
        return (Map<String, Object>) ((List<Object>) IflowIndex.index(project).get("iflows")).get(0);
    }

    private Map<String, String> variables() throws Exception {
        return ((List<Object>) flow().get("variables")).stream().map(o -> (Map<String, Object>) o).collect(Collectors.toMap(
                v -> v.get("kind") + ":" + v.get("name"), v -> hows(v.get("sets")) + "/" + hows(v.get("reads"))));
    }

    private static String hows(Object places) {
        return ((List<Object>) places).stream().map(p -> String.valueOf(((Map<String, Object>) p).get("how")))
                .collect(Collectors.joining(", "));
    }

    private List<String> unread() throws Exception {
        return ((List<Object>) flow().get("scriptsUnread")).stream().map(o -> (Map<String, Object>) o)
                .map(u -> String.valueOf(u.get("file")).replaceAll(".*/", "") + ": " + u.get("error")).toList();
    }

    @Test
    void sapsOwnFunctionsReadAConstantName() throws Exception {
        String shared = "<brick type='Dst' path='/Out/G'><arg>" + constant("Shared").replace("type='Func'", "type='Func' object_uid='r1'")
                + "</arg></brick>";
        mapping(transformation(field("dflt", "getHeader", constant("OrderId")) + field("dflt", "getProperty", constant("Region"))
                + field("dflt", "getHeader", "<brick object_uid='r1'/>") + shared
                + field("dflt", "getHeader", constant(null)) // nothing entered: no name
                + field("dflt", "concat", constant("NoName"), constant("NoName"))));
        assertEquals(Map.of("header:OrderId", "/MM_Order.mmap: getHeader", "property:Region", "/MM_Order.mmap: getProperty",
                "header:Shared", "/MM_Order.mmap: getHeader"), variables());
        assertEquals(List.of(), unread());
    }

    @Test
    void aNameTheMessageGivesIsNamedAsUnread() throws Exception {
        mapping(transformation(field("dflt", "getHeader", "<brick type='Src' path='/In/Name'/>")));
        assertEquals(Map.of(), variables());
        assertEquals(List.of("MM_Order.mmap: the name given to getHeader is not a constant"), unread());
    }

    @Test
    void aCustomFunctionReadsItsParametersAndLiteralNames() throws Exception {
        script("lib.groovy", """
                import com.sap.it.api.mapping.*

                /* context.getHeader("InComment") */
                def String lookup(String fallback, String name, MappingContext context) {
                    if (name == null) {
                        return fallback
                    }
                    else if (name == 'x') {
                        // context.getProperty("InComment")
                        context.setProperty("LastLookup", name)
                    }
                    return context.getProperty(name)
                }

                def void first(String[] names, Map<String, String> unused, Output output, MappingContext context) {
                    output.addValue(context.getHeader(names[0]))
                    output.addValue(fixed(context))
                }

                private static String fixed(MappingContext context) {
                    return context.getHeader('Fixed')
                }

                def String notUsed(String a, MappingContext context) {
                    return context.getHeader("NotUsed")
                }
                """);
        mapping(transformation(field("lib", "lookup", constant("none"), constant("Partner"))
                + field("lib", "lookup", constant("none"), constant("Plant"))
                + field("lib", "first", constant("OrderId"))), "lib.groovy");
        assertEquals(Map.of("property:Partner", "/MM_Order.mmap: lookup in lib.groovy",
                "property:Plant", "/MM_Order.mmap: lookup in lib.groovy",
                "property:LastLookup", "MM_Order.mmap: lookup in lib.groovy/",
                "header:OrderId", "/MM_Order.mmap: first in lib.groovy",
                "header:Fixed", "/MM_Order.mmap: first in lib.groovy"), variables());
        assertEquals(List.of(), unread());
    }

    @Test
    void whatCannotBeFollowedIsNamed() throws Exception {
        script("lib.groovy", """
                def String built(String name, MappingContext context) {
                    return context.getProperty("P_" + name)
                }
                def String helper(String name, MappingContext context) {
                    return inner(name, context)
                }
                def String inner(String name, MappingContext context) {
                    return context.getHeader(name)
                }
                """);
        mapping(transformation(field("lib", "built", constant("A")) + field("lib", "helper", constant("B"))
                + field("lib", "gone", constant("C")) + field("missing", "f", constant("D"))), "lib.groovy", "missing.groovy");
        assertEquals(Map.of(), variables());
        assertEquals(List.of("lib.groovy: built calls getProperty with a name that could not be followed (used by MM_Order.mmap)",
                "lib.groovy: helper calls getHeader with a name that could not be followed (used by MM_Order.mmap)",
                "lib.groovy: it has no function gone (used by MM_Order.mmap)",
                "missing: the script of f is not in the project (used by MM_Order.mmap)"), unread());
    }

    @Test
    void aCompressedMappingIsUnpacked() throws Exception {
        byte[] xml = transformation(field("dflt", "getProperty", constant("Zipped"))).getBytes(StandardCharsets.UTF_8);
        String text = Base64.getEncoder().withoutPadding().encodeToString(zip(zip(xml)));
        mapping("<blob type='zip' zipped='true'>!zip!" + text + "</blob>");
        assertEquals(Map.of("property:Zipped", "/MM_Order.mmap: getProperty"), variables());
    }

    private static byte[] zip(byte[] content) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("metadata"));
            z.write(content);
        }
        return out.toByteArray();
    }

    @Test
    void aMappingThatIsMissingOrUnknownIsNamed() throws Exception {
        assertEquals(List.of("MM_Order.mmap: not in the project"), unread());
        mapping("<other/>");
        assertEquals(List.of("MM_Order.mmap: it has no field mappings in the known form"), unread());
        Files.writeString(resources.resolve("mapping/MM_Order.mmap"), "no XML");
        assertEquals(1, unread().size());
    }
}
