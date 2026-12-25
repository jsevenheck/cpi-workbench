package io.cpiwb.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Headers and properties per iFlow, and the ProcessDirect and JMS links between iFlows, over two synthetic iFlows. */
@SuppressWarnings("unchecked")
class IflowVariablesTest {

    private static Map<String, Object> index() throws Exception {
        return IflowIndex.index(Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI()));
    }

    private static Map<String, Object> iflow(Map<String, Object> index, String name) {
        return ((List<Object>) index.get("iflows")).stream().map(o -> (Map<String, Object>) o)
                .filter(i -> name.equals(i.get("iflow"))).findFirst().orElseThrow();
    }

    /** kind:name -> "sets / reads" as the ways each was found, for compact assertions. */
    private static Map<String, String> variables(Map<String, Object> iflow) {
        return ((List<Object>) iflow.get("variables")).stream().map(o -> (Map<String, Object>) o).collect(Collectors.toMap(
                v -> v.get("kind") + ":" + v.get("name"),
                v -> hows(v.get("sets")) + " / " + hows(v.get("reads")) + (Boolean.TRUE.equals(v.get("notSet")) ? " (not set)" : ""),
                (a, b) -> a, java.util.TreeMap::new));
    }

    private static String hows(Object places) {
        return ((List<Object>) places).stream().map(p -> String.valueOf(((Map<String, Object>) p).get("how")))
                .collect(Collectors.joining(", "));
    }

    @Test
    void contentModifierRowsScriptsAndExpressions() throws Exception {
        Map<String, String> v = variables(iflow(index(), "Sender_Flow"));
        // A Delete is listed and sets nothing, and its other cells are not read (${property.Phantom}); a constant body
        // (${property.LiteralBody}) and a constant row's ${...} are text; an expression row is read after its
        // {{parameter}} is resolved; header names ignore case as Camel does, property names do not.
        assertEquals(new java.util.TreeMap<>(Map.ofEntries(
                Map.entry("header:OrderId", "Content Modifier: Create / "),
                Map.entry("header:Temp*", "Content Modifier: Delete / "),
                Map.entry("header:Literal", "Content Modifier: Create / "),
                Map.entry("header:FromParam", "Content Modifier: Create / "),
                Map.entry("header:DeleteOnly", "Content Modifier: Delete / enrich.groovy: getHeader (not set)"),
                Map.entry("header:X-Id", "enrich.groovy: setHeader / enrich.groovy: getHeader"),
                Map.entry("header:X-Source", " / Content Modifier: SourceId from header (not set)"),
                Map.entry("header:Region", " / enrich.groovy: getHeaders().get (not set)"),
                Map.entry("property:SourceId", "Content Modifier: Create / Content Modifier: OrderId from expression"),
                Map.entry("property:ParamProp", " / Content Modifier: FromParam from expression (not set)"),
                Map.entry("property:Prop", "enrich.groovy: setProperty / "),
                Map.entry("property:prop", " / enrich.groovy: getProperty (not set)"),
                Map.entry("property:Enriched", "enrich.groovy: setProperty / "))), v);
        // A name built at run time ("Dyn_" + region) is not listed; a script that is not in the project is named.
        List<Object> unread = (List<Object>) iflow(index(), "Sender_Flow").get("scriptsUnread");
        assertEquals(1, unread.size());
        assertEquals("Gone", ((Map<String, Object>) unread.get(0)).get("step"));
    }

    @Test
    void aRouteConditionReadsWhatAnotherIflowSets() throws Exception {
        Map<String, String> v = variables(iflow(index(), "Receiver_Flow"));
        assertEquals(" / condition (not set)", v.get("header:OrderId"));
        assertEquals(" / condition (not set)", v.get("property:Enriched"));
    }

    /** $name in an XML condition: the header, else the property (F39); unknown at import, so as the kind the iFlow sets. */
    @Test
    void anXpathConditionReadsVariables(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        Path model = tmp.resolve("iflows/Receiver_Flow/src/main/resources/scenarioflows/integrationflow/Receiver_Flow.iflw");
        java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replace("NonXML", "XML")
                .replace("${property.Enriched} = 'yes' and ${header.OrderId} != ''", "/Order[@id = $OrderId] and $Enriched = '$Not'")
                .replace("default=\"SequenceFlow_3\"/>", "default=\"SequenceFlow_3\"><bpmn2:outgoing>SequenceFlow_2</bpmn2:outgoing>"
                        + "<bpmn2:outgoing>SequenceFlow_3</bpmn2:outgoing></bpmn2:exclusiveGateway>"));
        Map<String, String> v = variables(iflow(IflowIndex.index(tmp), "Receiver_Flow"));
        assertEquals(" / Router: Enriched condition ($OrderId, header else property) (not set)", v.get("header:OrderId"));
        assertEquals(" / Router: Enriched condition ($Enriched, header else property) (not set)", v.get("header:Enriched"));
        assertNull(v.get("header:Not"), "text in a string literal");
    }

    /** A Filter in the iFlow that sets the names: the kind it sets, and a Delete is no set. */
    @Test
    void anXpathVariableIsListedAsTheKindTheIflowSets(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        Path model = tmp.resolve("iflows/Sender_Flow/src/main/resources/scenarioflows/integrationflow/Sender_Flow.iflw");
        java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replace("DeleteOnly", "Prop")
                .replaceFirst("<bpmn2:callActivity id=\"CallActivity_1\"", java.util.regex.Matcher.quoteReplacement(
                        "<bpmn2:callActivity id=\"CallActivity_9\" name=\"Pick\"><bpmn2:extensionElements>"
                        + "<ifl:property><key>activityType</key><value>Filter</value></ifl:property>"
                        + "<ifl:property><key>wrapContent</key><value>/a[$SourceId = $orderid or $Prop]</value></ifl:property>"
                        + "</bpmn2:extensionElements></bpmn2:callActivity><bpmn2:callActivity id=\"CallActivity_1\"")));
        Map<String, String> v = variables(iflow(IflowIndex.index(tmp), "Sender_Flow"));
        assertEquals("Content Modifier: Create / Content Modifier: OrderId from expression, Filter ($SourceId, header else property)",
                v.get("property:SourceId"));
        assertEquals("Content Modifier: Create / Filter ($orderid, header else property)", v.get("header:OrderId"));
        assertEquals("enrich.groovy: setProperty / Filter ($Prop, header else property)", v.get("property:Prop"));
        assertEquals("Content Modifier: Delete / ", v.get("header:Prop"));
    }

    @Test
    void xpathVariablesLeaveOutBoundNamesPrefixesAndStrings() {
        assertEquals(java.util.Set.of("Region", "max-qty"),
                IflowIndex.xpathVariables("for $i in //Item, $j in $i/x return $i[$Region = '$s' and @q < $max-qty and $ns:y]"));
        assertEquals(java.util.Set.of("margin", "x"), IflowIndex.xpathVariables("concat(1, $margin) or f(2, $x) (: $old :)"));
        assertEquals(java.util.Set.of("c"), IflowIndex.xpathVariables("let $a:=1, $b:=2 return $a + $b + $c"));
        assertEquals(java.util.Set.of(), IflowIndex.xpathVariables("let $a := 1 return some $b in (1) satisfies $a = $b"));
    }

    @Test
    void processDirectAndJmsLinkTheIflows() throws Exception {
        List<Map<String, Object>> links = ((List<Object>) index().get("links")).stream().map(o -> (Map<String, Object>) o).toList();
        Map<String, String> byAddress = links.stream().collect(Collectors.toMap(l -> l.get("adapter") + " " + l.get("address"),
                l -> ends(l.get("from")) + " -> " + ends(l.get("to")), (a, b) -> a, java.util.TreeMap::new));
        assertEquals(Map.of(
                "JMS Q_ORDERS", "Sender_Flow -> Receiver_Flow",
                "ProcessDirect /archive", "Receiver_Flow -> ",
                "ProcessDirect {{AuditAddress}}", "Receiver_Flow -> ",
                "ProcessDirect /orders/process", "Sender_Flow -> Receiver_Flow"), byAddress);
        // The address as written, when a parameter was resolved.
        Map<String, Object> pd = links.stream().filter(l -> "/orders/process".equals(l.get("address"))).findFirst().orElseThrow();
        assertEquals("{{PD_Target}}", ((Map<String, Object>) ((List<Object>) pd.get("from")).get(0)).get("written"));
        assertNull(((Map<String, Object>) ((List<Object>) pd.get("to")).get(0)).get("written"));
        assertNull(pd.get("unresolved"));
        // A parameter without a value stays as written and is marked: another iFlow with the same name is no proof.
        assertEquals(true, links.stream().filter(l -> "{{AuditAddress}}".equals(l.get("address"))).findFirst().orElseThrow()
                .get("unresolved"));
    }

    @Test
    void anEmptyParameterConnectsNothing(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        Path sender = tmp.resolve("iflows/Sender_Flow/src/main/resources/parameters.prop");
        java.nio.file.Files.writeString(sender, java.nio.file.Files.readString(sender).replace("PD_Target=/orders/process", "PD_Target="));
        Path receiver = tmp.resolve("iflows/Receiver_Flow/src/main/resources");
        Path model = receiver.resolve("scenarioflows/integrationflow/Receiver_Flow.iflw");
        java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replace("/orders/process", "{{dest}}"));
        java.nio.file.Files.writeString(receiver.resolve("parameters.prop"), "dest=\n");
        List<Map<String, Object>> links = ((List<Object>) IflowIndex.index(tmp).get("links")).stream()
                .map(o -> (Map<String, Object>) o).filter(l -> "ProcessDirect".equals(l.get("adapter"))).toList();
        Map<String, Object> sent = links.stream().filter(l -> "{{PD_Target}}".equals(l.get("address"))).findFirst().orElseThrow();
        Map<String, Object> received = links.stream().filter(l -> "{{dest}}".equals(l.get("address"))).findFirst().orElseThrow();
        assertEquals("Sender_Flow -> ", ends(sent.get("from")) + " -> " + ends(sent.get("to")));
        assertEquals(" -> Receiver_Flow", ends(received.get("from")) + " -> " + ends(received.get("to")));
        assertEquals(true, sent.get("unresolved"));
        assertEquals(true, received.get("unresolved"));
    }

    /** The same parameter name on both sides, empty or without a value: two ends on their own, the JMS link kept. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"PD_Target=\n", ""})
    void aSharedParameterWithoutAValueConnectsNothing(String value, @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        java.nio.file.Files.writeString(tmp.resolve("iflows/Sender_Flow/src/main/resources/parameters.prop"), value);
        Path receiver = tmp.resolve("iflows/Receiver_Flow/src/main/resources");
        Path model = receiver.resolve("scenarioflows/integrationflow/Receiver_Flow.iflw");
        java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replace("/orders/process", "{{PD_Target}}"));
        java.nio.file.Files.writeString(receiver.resolve("parameters.prop"), value);
        List<Map<String, Object>> links = ((List<Object>) IflowIndex.index(tmp).get("links")).stream()
                .map(o -> (Map<String, Object>) o).toList();
        List<String> pd = links.stream().filter(l -> "{{PD_Target}}".equals(l.get("address")))
                .map(l -> ends(l.get("from")) + " -> " + ends(l.get("to")) + " " + l.get("unresolved")).sorted().toList();
        assertEquals(List.of(" -> Receiver_Flow true", "Sender_Flow ->  true"), pd);
        assertEquals(1, links.stream().filter(l -> "Q_ORDERS".equals(l.get("address"))).count());
    }

    /** A part of an address or queue without a value: no link; with a value both sides meet (ProcessDirect and JMS). */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(delimiter = '|', value = {
            "/orders/{{PD_Target}}|/orders/{{PD_Target}}|PD_Target=process|/orders/process|false",
            "/orders/{{PD_Target}}|/orders/{{PD_Target}}|PD_Target=|/orders/{{PD_Target}}|true",
            "/orders/{{PD_Target}}|/orders/|PD_Target=|/orders/{{PD_Target}}|true",
            "Q_{{PD_Target}}|Q_{{PD_Target}}|PD_Target=|Q_{{PD_Target}}|true",
            "Q_{{PD_Target}}|Q_{{PD_Target}}|PD_Target=X|Q_X|false",
            "/orders/{{PD_Target}}|/orders/{{PD_Target}}|PD_Target={{Unset}}|/orders/{{PD_Target}}|true",
            "/orders/{{PD_Target}}|/orders/{{PD_Target}}|PD_Target={{PD_Target}}|/orders/{{PD_Target}}|true"})
    void anEmptyPartConnectsNothing(String sent, String received, String value, String address, boolean apart,
                                    @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        boolean jms = sent.startsWith("Q_");
        Path senderRes = tmp.resolve("iflows/Sender_Flow/src/main/resources");
        Path receiverRes = tmp.resolve("iflows/Receiver_Flow/src/main/resources");
        Path senderModel = senderRes.resolve("scenarioflows/integrationflow/Sender_Flow.iflw");
        Path receiverModel = receiverRes.resolve("scenarioflows/integrationflow/Receiver_Flow.iflw");
        String sm = java.nio.file.Files.readString(senderModel);
        String rm = java.nio.file.Files.readString(receiverModel);
        if (jms) {
            sm = sm.replace("Q_ORDERS", sent);
            rm = rm.replace("Q_ORDERS", received);
        } else {
            sm = sm.replace("{{PD_Target}}", sent);
            rm = rm.replace("/orders/process", received);
        }
        java.nio.file.Files.writeString(senderModel, sm);
        java.nio.file.Files.writeString(receiverModel, rm);
        java.nio.file.Files.writeString(senderRes.resolve("parameters.prop"), value + "\n");
        java.nio.file.Files.writeString(receiverRes.resolve("parameters.prop"), value + "\n");
        List<String> found = ((List<Object>) IflowIndex.index(tmp).get("links")).stream().map(o -> (Map<String, Object>) o)
                .filter(l -> (jms ? "JMS" : "ProcessDirect").equals(l.get("adapter")))
                .filter(l -> address.equals(l.get("address")) || received.equals(l.get("address")))
                .map(l -> ends(l.get("from")) + " -> " + ends(l.get("to"))).sorted().toList();
        assertEquals(apart ? List.of(" -> Receiver_Flow", "Sender_Flow -> ") : List.of("Sender_Flow -> Receiver_Flow"), found);
    }

    /** The names Receiver_Flow reads and does not set, with what its ProcessDirect caller Sender_Flow does for each. */
    private static Map<String, String> callers(Path project, String allowed) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = project.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Path receiver = project.resolve("iflows/Receiver_Flow/src/main/resources");
        Path model = receiver.resolve("scenarioflows/integrationflow/Receiver_Flow.iflw");
        if (allowed != null) {
            java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replace("name=\"Receiver flow\">",
                    "name=\"Receiver flow\"><bpmn2:extensionElements><ifl:property><key>allowedHeaderList</key><value>" + allowed
                            + "</value></ifl:property></bpmn2:extensionElements>"));
        }
        java.nio.file.Files.writeString(receiver.resolve("parameters.prop"), "Allowed=OrderId|X-.*\n");
        return ((List<Object>) iflow(IflowIndex.index(project), "Receiver_Flow").get("variables")).stream()
                .map(o -> (Map<String, Object>) o).filter(v -> v.get("callers") != null).collect(Collectors.toMap(
                        v -> v.get("kind") + ":" + v.get("name"),
                        v -> ((List<Object>) v.get("callers")).stream().map(o -> (Map<String, Object>) o)
                                .map(c -> c.get("iflow") + " " + c.get("arrives") + " " + hows(c.get("sets"))).collect(Collectors.joining(", "))));
    }

    /** ProcessDirect passes on the headers the called iFlow allows, and no exchange property (F70). */
    @Test
    void aCallersHeaderArrivesOnlyIfAllowedAndItsPropertyNever(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        String set = " Content Modifier: Create";
        Map<String, String> none = Map.of("header:OrderId", "Sender_Flow no" + set, "property:Enriched", "Sender_Flow no enrich.groovy: setProperty");
        assertEquals(none, callers(tmp, null));
        assertEquals(none, callers(tmp, ""));
        assertEquals("Sender_Flow no" + set, callers(tmp, "Order|X-Id").get("header:OrderId"));
        for (String allowed : List.of("*", "OrderId", "X-Id|Order.*", "{{Allowed}}")) {
            assertEquals("Sender_Flow yes" + set, callers(tmp, allowed).get("header:OrderId"), allowed);
            assertEquals(none.get("property:Enriched"), callers(tmp, allowed).get("property:Enriched"), allowed);
        }
        assertEquals("Sender_Flow unknown" + set, callers(tmp, "{{NoValue}}").get("header:OrderId"));
        // Only what the called iFlow reads without setting it asks for a caller.
        assertNull(((Map<String, Object>) ((List<Object>) iflow(IflowIndex.index(tmp), "Sender_Flow").get("variables")).get(0)).get("callers"));
        // Without the ProcessDirect link (the JMS link stays) nothing is said.
        java.nio.file.Files.writeString(tmp.resolve("iflows/Sender_Flow/src/main/resources/parameters.prop"), "PD_Target=/other\n");
        assertEquals(0, ((List<Object>) iflow(IflowIndex.index(tmp), "Receiver_Flow").get("variables")).stream()
                .filter(v -> ((Map<String, Object>) v).get("callers") != null).count());
    }

    @Test
    void allowedHeadersAreARegularExpression() {
        // SAP's examples (S58).
        assertEquals("yes", IflowIndex.headerCrosses("AB_[0-9]|ABC", "AB_7").arrives());
        assertEquals("yes", IflowIndex.headerCrosses("AB_[0-9]|ABC", "ABC").arrives());
        assertEquals("no", IflowIndex.headerCrosses("AB_[0-9]|ABC", "AB_71").arrives());
        assertEquals("no", IflowIndex.headerCrosses("Ord", "OrderId").arrives());
        // What SAP leaves open is no guess: case, spaces, an expression that is none, headers the runtime uses.
        assertEquals("unknown", IflowIndex.headerCrosses("orderid", "OrderId").arrives());
        assertEquals("unknown", IflowIndex.headerCrosses("X-Id | OrderId", "OrderId").arrives());
        assertEquals("unknown", IflowIndex.headerCrosses("X-*|*", "OrderId").arrives());
        assertEquals("yes", IflowIndex.headerCrosses("*|OrderId", "OrderId").arrives());
        assertEquals("unknown", IflowIndex.headerCrosses("", "SAP_ApplicationID").arrives());
        assertEquals("unknown", IflowIndex.headerCrosses(null, "CamelHttpPath").arrives());
    }

    @Test
    void stepsThatCannotBeReadMakeTheIflowsHeadersIncomplete(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path src = Path.of(IflowVariablesTest.class.getResource("/iflow-links").toURI());
        try (var files = java.nio.file.Files.walk(src)) {
            for (Path f : files.toList()) {
                Path to = tmp.resolve(src.relativize(f).toString());
                if (java.nio.file.Files.isDirectory(f)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(f, to);
            }
        }
        Path model = tmp.resolve("iflows/Sender_Flow/src/main/resources/scenarioflows/integrationflow/Sender_Flow.iflw");
        java.nio.file.Files.writeString(model, java.nio.file.Files.readString(model).replaceFirst("&lt;/row&gt;", "&lt;/broken&gt;"));
        Map<String, Object> sender = iflow(IflowIndex.index(tmp), "Sender_Flow");
        org.junit.jupiter.api.Assertions.assertNotNull(sender.get("error"));
        // The parameters are still read: only the steps failed.
        org.junit.jupiter.api.Assertions.assertFalse(((List<Object>) sender.get("parameters")).isEmpty());
    }

    private static String ends(Object list) {
        return ((List<Object>) list).stream().map(e -> String.valueOf(((Map<String, Object>) e).get("iflow")))
                .collect(Collectors.joining(", "));
    }
}
