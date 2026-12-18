package com.abdelama.mm7;

import static com.abdelama.mm7.Mm7Soap.add;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.xml.soap.AttachmentPart;
import jakarta.xml.soap.MimeHeaders;
import jakarta.xml.soap.SOAPBody;
import jakarta.xml.soap.SOAPElement;
import jakarta.xml.soap.SOAPEnvelope;
import jakarta.xml.soap.SOAPException;
import jakarta.xml.soap.SOAPFault;
import jakarta.xml.soap.SOAPHeader;
import jakarta.xml.soap.SOAPHeaderElement;
import jakarta.xml.soap.SOAPMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.System.Logger.Level;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.xml.namespace.QName;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * An HTTP endpoint that receives requests from an MMSC: delivery reports ({@code DeliveryReportReq}), read replies
 * ({@code ReadReplyReq}) and mobile-originated messages ({@code DeliverReq}).
 *
 * <p>Each request is passed to a handler and then acknowledged with the matching {@code ...Rsp} and status 1000.
 * If the handler throws, the MMSC gets a SOAP fault with status 3000 instead, so it can retry.
 *
 * <pre>{@code
 * try (Mm7Listener listener = Mm7Listener.start(new InetSocketAddress(3812), request ->
 *         System.out.println(request.type() + " " + request.fields()))) {
 *     ...
 * }
 * }</pre>
 */
public final class Mm7Listener implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(Mm7Listener.class.getName());

    /**
     * A request received from the MMSC.
     *
     * @param type          the request element name, for example {@code DeliveryReportReq}
     * @param transactionId the {@code TransactionID} header, or {@code null}
     * @param fields        text of each element in the request, keyed by its path below the request element, for
     *                      example {@code MessageID}, {@code MMStatus} or {@code Sender/Number}
     * @param attachments   SOAP attachments (the message content of a {@code DeliverReq})
     * @param xml           the SOAP envelope, for logging
     */
    public record Request(
            String type,
            String transactionId,
            Map<String, String> fields,
            List<Attachment> attachments,
            String xml) {
    }

    private final HttpServer server;
    private final ExecutorService executor;

    private Mm7Listener(HttpServer server, ExecutorService executor) {
        this.server = server;
        this.executor = executor;
    }

    /**
     * Start listening on all paths of the given address.
     *
     * @param address where to listen; use port 0 to pick a free port
     * @param handler called once per request, possibly from several threads at once
     */
    public static Mm7Listener start(InetSocketAddress address, Consumer<Request> handler) throws IOException {
        Objects.requireNonNull(handler, "handler");
        HttpServer server = HttpServer.create(address, 0);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        server.setExecutor(executor);
        server.createContext("/", exchange -> handle(exchange, handler));
        server.start();
        return new Mm7Listener(server, executor);
    }

    /** The port actually listened on. */
    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(1);
        executor.shutdown();
    }

    private static void handle(HttpExchange exchange, Consumer<Request> handler) throws IOException {
        try (exchange) {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().add("Allow", "POST");
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            byte[] body;
            try (InputStream in = exchange.getRequestBody()) {
                body = in.readAllBytes();
            }
            MimeHeaders headers = new MimeHeaders();
            exchange.getRequestHeaders().forEach((name, values) -> values.forEach(v -> headers.addHeader(name, v)));

            SOAPMessage response;
            int status;
            try {
                SOAPMessage soap = Mm7Soap.parse(headers, body);
                Request request = toRequest(soap);
                LOG.log(Level.DEBUG, () -> "MM7 " + request.type() + " received:\n" + request.xml());
                try {
                    handler.accept(request);
                    response = acknowledge(soap, request);
                    status = 200;
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Handler failed for " + request.type(), e);
                    response = fault(soap, "Server", 3000, "Server Error");
                    status = 500;
                }
            } catch (SOAPException | IOException | RuntimeException e) {
                LOG.log(Level.WARNING, "Rejected an MM7 request that could not be parsed", e);
                response = fault(null, "Client", 2007, "Message format corrupt");
                status = 500;
            }
            send(exchange, status, response);
        } catch (SOAPException e) {
            LOG.log(Level.ERROR, "Could not build an MM7 response", e);
            exchange.sendResponseHeaders(500, -1);
        }
    }

    private static Request toRequest(SOAPMessage soap) throws SOAPException {
        Element req = Mm7Soap.firstChildElement(soap.getSOAPBody());
        if (req == null) {
            throw new SOAPException("The SOAP body is empty");
        }
        SOAPHeader header = soap.getSOAPHeader();
        String transactionId = header == null ? null : Mm7Soap.text(header, "TransactionID");

        Map<String, String> fields = new LinkedHashMap<>();
        collectFields(req, "", fields);

        List<Attachment> attachments = new ArrayList<>();
        for (Iterator<AttachmentPart> it = soap.getAttachments(); it.hasNext(); ) {
            AttachmentPart part = it.next();
            String name = part.getContentId() != null ? part.getContentId().replaceAll("^<|>$", "") : "attachment";
            attachments.add(new Attachment(name, part.getContentType(), part.getRawContentBytes()));
        }
        return new Request(Mm7Soap.localName(req), transactionId, Collections.unmodifiableMap(fields),
                List.copyOf(attachments), Mm7Soap.envelopeXml(soap));
    }

    private static void collectFields(Element element, String prefix, Map<String, String> fields) {
        boolean hasChildElements = false;
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                hasChildElements = true;
                collectFields(child, prefix + Mm7Soap.localName(child) + "/", fields);
            }
        }
        if (!hasChildElements && !prefix.isEmpty()) {
            fields.putIfAbsent(prefix.substring(0, prefix.length() - 1), element.getTextContent().trim());
        }
    }

    /** Build the {@code ...Rsp} for a request, echoing its namespace, version and transaction ID. */
    private static SOAPMessage acknowledge(SOAPMessage soap, Request request) throws SOAPException {
        Element req = Mm7Soap.firstChildElement(soap.getSOAPBody());
        String ns = req.getNamespaceURI() != null ? req.getNamespaceURI() : Mm7Config.DEFAULT_NAMESPACE;
        String type = request.type();
        String rspName = (type.endsWith("Req") ? type.substring(0, type.length() - 3) : type) + "Rsp";

        SOAPMessage response = Mm7Soap.newMessage();
        SOAPEnvelope envelope = response.getSOAPPart().getEnvelope();
        if (request.transactionId() != null) {
            SOAPHeader header = envelope.getHeader() != null ? envelope.getHeader() : envelope.addHeader();
            SOAPHeaderElement tx = header.addHeaderElement(new QName(ns, "TransactionID", "mm7"));
            tx.setMustUnderstand(true);
            tx.setValue(request.transactionId());
        }
        SOAPElement rsp = envelope.getBody().addBodyElement(new QName(ns, rspName));
        String version = request.fields().get("MM7Version");
        add(rsp, "MM7Version", version != null ? version : Mm7Config.DEFAULT_MM7_VERSION);
        addStatus(rsp, 1000, "Success");
        response.saveChanges();
        return response;
    }

    private static SOAPMessage fault(SOAPMessage request, String faultCode, int statusCode, String statusText)
            throws SOAPException {
        String ns = Mm7Config.DEFAULT_NAMESPACE;
        if (request != null) {
            Element req = Mm7Soap.firstChildElement(request.getSOAPBody());
            if (req != null && req.getNamespaceURI() != null) {
                ns = req.getNamespaceURI();
            }
        }
        SOAPMessage response = Mm7Soap.newMessage();
        SOAPBody body = response.getSOAPPart().getEnvelope().getBody();
        SOAPFault fault = body.addFault(new QName(body.getNamespaceURI(), faultCode), statusText);
        SOAPElement error = fault.addDetail().addDetailEntry(new QName(ns, "VASPErrorRsp"));
        add(error, "MM7Version", Mm7Config.DEFAULT_MM7_VERSION);
        addStatus(error, statusCode, statusText);
        response.saveChanges();
        return response;
    }

    private static void addStatus(SOAPElement parent, int code, String text) throws SOAPException {
        SOAPElement status = add(parent, "Status");
        add(status, "StatusCode", Integer.toString(code));
        add(status, "StatusText", text);
    }

    private static void send(HttpExchange exchange, int status, SOAPMessage response)
            throws IOException, SOAPException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.writeTo(out);
        String contentType = Mm7Soap.headerValue(response.getMimeHeaders(), "Content-Type");
        exchange.getResponseHeaders().set("Content-Type",
                contentType != null ? contentType : "text/xml; charset=utf-8");
        byte[] bytes = out.toByteArray();
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
        LOG.log(Level.DEBUG, () -> "MM7 response HTTP " + status + ":\n" + new String(bytes, StandardCharsets.UTF_8));
    }
}
