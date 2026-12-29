package io.cpiwb.groovy;

import java.nio.charset.StandardCharsets;
import com.sap.gateway.ip.core.customdev.util.SoapHeader;
import org.apache.camel.Exchange;

import javax.activation.DataHandler;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Implementation of the CPI script {@code Message} on top of a real Apache Camel exchange, so that
 * {@code getBody(Class)}, {@code getHeader(String, Class)} and header name handling behave like on
 * Cloud Integration (Camel type converters, case-insensitive header names).
 * The public API classes for Script API v1/v2 extend this class; it holds the methods both
 * messages share. {@code A} is the API's attachment type.
 */
public abstract class MessageSupport<A> {

    private final Exchange exchange;
    private final Map<String, A> attachments = new LinkedHashMap<>();
    private final long created = System.currentTimeMillis();
    private List<SoapHeader> soapHeaders = new ArrayList<>();

    protected MessageSupport(Exchange exchange) {
        this.exchange = exchange;
    }

    /** The underlying Camel exchange (not part of SAP's API). */
    public Exchange getExchangeForSimulator() {
        return exchange;
    }

    /** The iFlow the script runs in and the answers of its ProcessDirect calls, as the run was given them. */
    private String iflowId;
    private List<Map<String, Object>> processDirect = List.of();
    private final List<Map<String, Object>> processDirectCalls = new ArrayList<>();

    void simulate(String iflowId, List<Map<String, Object>> processDirect) {
        this.iflowId = iflowId;
        this.processDirect = processDirect;
    }

    /** What message.exchange.context.name returns when the run gives no iFlow id and the script is in no iFlow. */
    static final String DEFAULT_IFLOW_ID = "SimulatedIFlow";
    private boolean defaultIflowIdRead;

    protected String iflowIdForSimulator() {
        if (iflowId == null) {
            defaultIflowIdRead = true;
            return DEFAULT_IFLOW_ID;
        }
        return iflowId;
    }

    boolean defaultIflowIdRead() {
        return defaultIflowIdRead;
    }

    /**
     * Records a ProcessDirect call and returns the answer given for its address, or null when none was given.
     * Public for the v2 message's class loader; the result map has "body" or "error".
     */
    protected Map<String, Object> processDirectForSimulator(String address, byte[] content) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("address", address);
        call.put("body", content == null ? null : new String(content, StandardCharsets.UTF_8));
        processDirectCalls.add(call);
        for (Map<String, Object> answer : processDirect) {
            if (address != null && address.equals(answer.get("address"))) {
                return answer;
            }
        }
        return null;
    }

    List<Map<String, Object>> processDirectCalls() {
        return processDirectCalls;
    }

    protected long createdForSimulator() {
        return created;
    }

    /** Wraps content into the API's attachment type. */
    protected abstract A attachment(DataHandler content);

    /** The content of an attachment of the API's type. */
    protected abstract DataHandler content(A attachment);

    /** The attachments by name; the map is live, as the script may change it. */
    protected Map<String, A> attachmentMap() {
        return attachments;
    }

    /**
     * SOAP headers received by a SOAP channel; set ones are sent by the receiver channel. SAP's v1 interface
     * has these methods; its v2 interface does not, but a tenant's v2 message class does (docs/plan.md F49).
     * That the v2 list holds the same {@code SoapHeader} class is an assumption.
     */
    public List<SoapHeader> getSoapHeaders() {
        return soapHeaders;
    }

    public void setSoapHeaders(List<SoapHeader> headers) {
        soapHeaders = headers == null ? new ArrayList<>() : new ArrayList<>(headers);
    }

    public void clearSoapHeaders() {
        soapHeaders.clear();
    }

    public Object getBody() {
        return exchange.getIn().getBody();
    }

    public <T> T getBody(Class<T> type) {
        return exchange.getIn().getBody(type);
    }

    public void setBody(Object body) {
        exchange.getIn().setBody(body);
    }

    public long getBodySize() {
        byte[] b = exchange.getIn().getBody(byte[].class);
        return b == null ? 0 : b.length;
    }

    public Map<String, Object> getHeaders() {
        return exchange.getIn().getHeaders();
    }

    public <T> T getHeader(String name, Class<T> type) {
        return exchange.getIn().getHeader(name, type);
    }

    public void setHeader(String name, Object value) {
        exchange.getIn().setHeader(name, value);
    }

    public void setHeaders(Map<String, Object> headers) {
        exchange.getIn().setHeaders(headers);
    }

    public Map<String, Object> getProperties() {
        return exchange.getProperties();
    }

    public Object getProperty(String name) {
        return exchange.getProperty(name);
    }

    public void setProperty(String name, Object value) {
        exchange.setProperty(name, value);
    }

    public void setProperties(Map<String, Object> properties) {
        // A copy first: the map may be the one getProperties returned, which clear() would empty.
        Map<String, Object> copy = properties == null ? Map.of() : new java.util.LinkedHashMap<>(properties);
        exchange.getProperties().clear();
        // Assumption: each entry as setProperty, so a null value is left out as Camel's setProperty does;
        // putAll threw an NPE (ConcurrentHashMap). What a tenant does with a null value is not verified.
        copy.forEach(exchange::setProperty);
    }

    /** The attachments' contents by name; writes to this map add or replace attachments. */
    public Map<String, DataHandler> getAttachments() {
        return new AbstractMap<>() {
            @Override
            public DataHandler put(String key, DataHandler value) {
                A old = attachments.put(key, attachment(value));
                return old == null ? null : content(old);
            }

            @Override
            public Set<Entry<String, DataHandler>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public int size() {
                        return attachments.size();
                    }

                    @Override
                    public Iterator<Entry<String, DataHandler>> iterator() {
                        Iterator<Entry<String, A>> it = attachments.entrySet().iterator();
                        return new Iterator<>() {
                            public boolean hasNext() { return it.hasNext(); }
                            public Entry<String, DataHandler> next() {
                                Entry<String, A> e = it.next();
                                return new SimpleImmutableEntry<>(e.getKey(), content(e.getValue()));
                            }
                            public void remove() { it.remove(); }
                        };
                    }
                };
            }
        };
    }

    public void setAttachments(Map<String, DataHandler> map) {
        attachments.clear();
        if (map != null) {
            map.forEach((k, v) -> attachments.put(k, attachment(v)));
        }
    }

    public long getAttachmentsSize() {
        long size = 0;
        for (A a : attachments.values()) {
            size += AttachmentHeaders.size(content(a));
        }
        return size;
    }

    @Override
    public String toString() {
        return getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(this));
    }
}
