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
        assertEquals(Map.of(
                "header:OrderId", "Content Modifier: Create / ",
                "header:Temp*", "Content Modifier: Delete / ",
                "header:X-Source", " / Content Modifier: SourceId from header (not set)",
                "header:Region", " / enrich.groovy: getHeaders().get (not set)",
                "property:SourceId", "Content Modifier: Create / headerTable",
                "property:Enriched", "enrich.groovy: setProperty / "), v);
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

    private static String ends(Object list) {
        return ((List<Object>) list).stream().map(e -> String.valueOf(((Map<String, Object>) e).get("iflow")))
                .collect(Collectors.joining(", "));
    }
}
