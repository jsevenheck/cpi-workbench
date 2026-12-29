package com.sap.it.script.v2.api;

import com.sap.it.script.v2.api.extensions.ExchangeExtensionFunctions;
import com.sap.it.script.v2.api.extensions.ExtensionFunctions;
import com.sap.it.script.v2.api.extensions.ProcessDirectService;
import com.sap.it.script.v2.api.attachment.DefaultAttachment;
import com.sap.it.script.v2.api.exceptions.ProcessDirectInvocationException;
import io.cpiwb.groovy.MessageSupport;
import org.apache.camel.Exchange;
import org.apache.camel.StreamCache;

import javax.activation.DataHandler;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Script API v2 message ({@code com.sap.it.script.v2.api.Message}), a clean-room implementation of
 * the methods of SAP's published interface ({@code com.sap.cloud.script:script.v2.api} 4.2.2) and the
 * SOAP header list, which a tenant's v2 message class also has (docs/plan.md F49). Not offered: the v1
 * {@code AttachmentWrapper} methods (a tenant's class lacks them too) and {@code setProxyHandler}, whose
 * type is not published.
 */
public class Message extends MessageSupport<Attachment> {

    public Message(Exchange exchange) {
        super(exchange);
    }

    @Override
    protected Attachment attachment(DataHandler content) {
        return new DefaultAttachment(content);
    }

    @Override
    protected DataHandler content(Attachment attachment) {
        return attachment == null ? null : attachment.getDataHandler();
    }

    public Object getHeader(String name) {
        return getExchangeForSimulator().getIn().getHeader(name);
    }

    public Object getHeader(String name, Object defaultValue) {
        return getExchangeForSimulator().getIn().getHeader(name, defaultValue);
    }

    public void addAttachmentHeader(String name, String value, Attachment attachment) {
        attachment.addHeader(name, value);
    }

    public void setAttachmentHeader(String name, String value, Attachment attachment) {
        attachment.setHeader(name, value);
    }

    public String getAttachmentHeader(String name, Attachment attachment) {
        return attachment.getHeader(name);
    }

    public void removeAttachmentHeader(String name, Attachment attachment) {
        attachment.removeHeader(name);
    }

    public Map<String, Attachment> getAttachmentObjects() {
        return attachmentMap();
    }

    public void setAttachmentObjects(Map<String, Attachment> map) {
        attachmentMap().clear();
        if (map != null) {
            attachmentMap().putAll(map);
        }
    }

    public void addAttachmentObject(String id, Attachment attachment) {
        attachmentMap().put(id, attachment);
    }

    public void clearAttachments() {
        attachmentMap().clear();
    }

    /** Rewinds a stream body so it can be read again. */
    public void resetBodyStream() {
        Object body = getBody();
        try {
            if (body instanceof StreamCache) {
                ((StreamCache) body).reset();
            } else if (body instanceof InputStream && ((InputStream) body).markSupported()) {
                ((InputStream) body).reset();
            }
        } catch (IOException e) {
            throw new IllegalStateException("The body stream cannot be reset: " + e.getMessage(), e);
        }
    }

    /**
     * {@code message.exchange}: only {@code exchange.context.name}, which on a tenant is the iFlow's technical id
     * (reported from a tenant, docs/plan.md F73). The rest of the internal class is not published.
     */
    public Object getExchange() {
        return new ExchangeView(this);
    }

    /** What the simulator has of the tenant's internal {@code Exchange}. */
    public static final class ExchangeView {
        private final Message message;

        ExchangeView(Message message) {
            this.message = message;
        }

        public Object getContext() {
            return new ContextView(message);
        }

        public Object propertyMissing(String name) {
            throw notSimulated("message.exchange." + name);
        }

        public Object methodMissing(String name, Object args) {
            throw notSimulated("message.exchange." + name + "()");
        }
    }

    /** {@code message.exchange.context}. */
    public static final class ContextView {
        private final Message message;

        ContextView(Message message) {
            this.message = message;
        }

        public String getName() {
            return message.iflowIdForSimulator();
        }

        public Object propertyMissing(String name) {
            throw notSimulated("message.exchange.context." + name);
        }

        public Object methodMissing(String name, Object args) {
            throw notSimulated("message.exchange.context." + name + "()");
        }
    }

    private static UnsupportedOperationException notSimulated(String what) {
        return new UnsupportedOperationException("UnsupportedInSimulator: " + what + " is not simulated.");
    }

    public ExtensionFunctions getExtensionFunctions(Class<? extends ExtensionFunctions> type) {
        if (type == ExchangeExtensionFunctions.class) {
            long created = createdForSimulator();
            return new ExchangeExtensionFunctions() {
                public long getCreated() { return created; }
                public long getExchangeCreated() { return created; }
            };
        }
        if (type == ProcessDirectService.class) {
            return (ProcessDirectService) this::invoke;
        }
        throw new IllegalArgumentException("Unknown extension functions type: " + type);
    }

    /** A ProcessDirect call: answered as the run was given it (processDirect), never sent anywhere. */
    private Payload invoke(String address, InputStream content) throws ProcessDirectInvocationException {
        byte[] sent;
        try {
            sent = content == null ? null : content.readAllBytes();
        } catch (IOException e) {
            throw new ProcessDirectInvocationException("The content could not be read: " + e.getMessage(), e);
        }
        Map<String, Object> answer = processDirectForSimulator(address, sent);
        if (answer == null) {
            throw new UnsupportedOperationException("UnsupportedInSimulator: ProcessDirectService.invokeProcessDirect("
                    + address + ") calls another integration flow, which the simulator does not run. It needs a given "
                    + "answer for this address (MCP run_groovy: processDirect; the app's Groovy tab has no such setting).");
        }
        if (answer.get("error") != null) {
            throw new ProcessDirectInvocationException(answer.get("error").toString());
        }
        Object body = answer.get("body");
        byte[] bytes = (body == null ? "" : body.toString()).getBytes(StandardCharsets.UTF_8);
        return () -> new ByteArrayInputStream(bytes);
    }
}
