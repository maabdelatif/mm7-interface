package com.abdelama.mm7;

import static com.abdelama.mm7.Mm7Soap.add;
import static com.abdelama.mm7.Mm7Soap.addAddress;

import jakarta.xml.soap.AttachmentPart;
import jakarta.xml.soap.MimeHeader;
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
import java.lang.System.Logger.Level;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.xml.namespace.QName;
import org.w3c.dom.Element;

/**
 * Sends MMS messages to an MMSC over MM7 ({@code SubmitReq}).
 *
 * <p>A client is immutable and thread-safe; create one per MMSC and reuse it.
 *
 * <pre>{@code
 * Mm7Client client = new Mm7Client(Mm7Config.builder(URI.create("https://mmsc.example.com/mm7"))
 *         .credentials("user", "secret")
 *         .vaspId("4000")
 *         .build());
 * SubmitResult result = client.submit(MmsMessage.builder().to("447700900123").text("Hi").build());
 * }</pre>
 */
public final class Mm7Client {

    private static final System.Logger LOG = System.getLogger(Mm7Client.class.getName());

    /** Headers that {@link HttpClient} sets itself and refuses to accept. */
    private static final Set<String> RESTRICTED_HEADERS = Set.of("content-length", "host", "connection", "expect", "upgrade");

    private final Mm7Config config;
    private final HttpClient http;

    public Mm7Client(Mm7Config config) {
        this(config, HttpClient.newBuilder().connectTimeout(config.timeout()).build());
    }

    /** Use your own {@link HttpClient}, for example to configure a proxy or TLS. */
    public Mm7Client(Mm7Config config, HttpClient http) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
    }

    public Mm7Config config() {
        return config;
    }

    /**
     * Submit a message and wait for the MMSC's answer.
     *
     * @return the MMSC's answer; check {@link SubmitResult#isSuccess()}
     * @throws Mm7Exception if the MMSC cannot be reached or its answer is not a valid MM7 response
     */
    public SubmitResult submit(MmsMessage message) throws Mm7Exception {
        String transactionId = UUID.randomUUID().toString();
        SOAPMessage request = buildSubmitRequest(message, transactionId);
        LOG.log(Level.DEBUG, () -> "MM7 request to " + config.endpoint() + ":\n" + Mm7Soap.envelopeXml(request));

        HttpResponse<byte[]> response = post(request);
        LOG.log(Level.DEBUG, () -> "MM7 response HTTP " + response.statusCode() + ":\n"
                + new String(response.body(), StandardCharsets.UTF_8));
        return parseResponse(transactionId, response);
    }

    /** Build the {@code SubmitReq} SOAP message without sending it, for example to inspect or log it. */
    public SOAPMessage buildSubmitRequest(MmsMessage message) throws Mm7Exception {
        return buildSubmitRequest(message, UUID.randomUUID().toString());
    }

    private SOAPMessage buildSubmitRequest(MmsMessage message, String transactionId) throws Mm7Exception {
        Objects.requireNonNull(message, "message");
        String ns = config.namespace();
        try {
            SOAPMessage soap = Mm7Soap.newMessage();
            SOAPEnvelope envelope = soap.getSOAPPart().getEnvelope();

            SOAPHeader header = envelope.getHeader() != null ? envelope.getHeader() : envelope.addHeader();
            SOAPHeaderElement tx = header.addHeaderElement(new QName(ns, "TransactionID", "mm7"));
            tx.setMustUnderstand(true);
            tx.setValue(transactionId);

            SOAPBody body = envelope.getBody();
            SOAPElement req = body.addBodyElement(new QName(ns, "SubmitReq"));
            add(req, "MM7Version", config.mm7Version());

            if (config.vaspId() != null || config.vasId() != null || config.senderAddress() != null) {
                SOAPElement sender = add(req, "SenderIdentification");
                addIfSet(sender, "VASPID", config.vaspId());
                addIfSet(sender, "VASID", config.vasId());
                if (config.senderAddress() != null) {
                    addAddress(add(sender, "SenderAddress"), config.senderAddress());
                }
            }

            SOAPElement recipients = add(req, "Recipients");
            addRecipients(recipients, "To", message.to());
            addRecipients(recipients, "Cc", message.cc());
            addRecipients(recipients, "Bcc", message.bcc());

            addIfSet(req, "AccessNumber", config.accessNumber());
            addIfSet(req, "ServiceCode", config.serviceCode());
            add(req, "DeliveryReport", Boolean.toString(config.deliveryReport()));
            add(req, "ReadReply", Boolean.toString(config.readReply()));
            addIfSet(req, "Subject", message.subject());
            addIfSet(req, "ChargedParty", config.chargedParty());
            addIfSet(req, "ChargedPartyID", config.chargedPartyId());

            if (message.hasContent()) {
                Mm7Soap.Multipart content = Mm7Soap.multipart(message.text(), message.attachments());
                String contentId = Mm7Soap.newContentId("content");

                AttachmentPart part = soap.createAttachmentPart();
                part.setRawContentBytes(content.body(), 0, content.body().length, content.contentType());
                part.setContentId("<" + contentId + ">");
                soap.addAttachmentPart(part);

                SOAPElement contentRef = add(req, "Content");
                contentRef.setAttribute("href", "cid:" + contentId);
                contentRef.setAttribute("allowAdaptations", "true");
            }

            soap.saveChanges();
            return soap;
        } catch (SOAPException e) {
            throw new Mm7Exception("Could not build SubmitReq: " + e.getMessage(), e);
        }
    }

    private static void addIfSet(SOAPElement parent, String name, String value) throws SOAPException {
        if (value != null && !value.isBlank()) {
            add(parent, name, value);
        }
    }

    private static void addRecipients(SOAPElement recipients, String kind, List<String> addresses)
            throws SOAPException {
        if (addresses.isEmpty()) {
            return;
        }
        SOAPElement group = add(recipients, kind);
        for (String address : addresses) {
            addAddress(group, address);
        }
    }

    private HttpResponse<byte[]> post(SOAPMessage request) throws Mm7Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try {
            request.writeTo(body);
        } catch (SOAPException | IOException e) {
            throw new Mm7Exception("Could not serialise SubmitReq: " + e.getMessage(), e);
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(config.endpoint())
                .timeout(config.timeout())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        for (Iterator<MimeHeader> it = request.getMimeHeaders().getAllHeaders(); it.hasNext(); ) {
            MimeHeader h = it.next();
            if (!RESTRICTED_HEADERS.contains(h.getName().toLowerCase(Locale.ROOT))) {
                builder.header(h.getName(), h.getValue());
            }
        }
        if (request.getMimeHeaders().getHeader("SOAPAction") == null) {
            builder.header("SOAPAction", "\"\"");
        }
        if (config.username() != null) {
            String credentials = config.username() + ":" + Objects.requireNonNullElse(config.password(), "");
            builder.header("Authorization",
                    "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }

        try {
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new Mm7Exception("Could not reach MMSC at " + config.endpoint() + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Mm7Exception("Interrupted while waiting for the MMSC", e);
        }
    }

    private static SubmitResult parseResponse(String transactionId, HttpResponse<byte[]> response)
            throws Mm7Exception {
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        String lowerType = contentType.toLowerCase(Locale.ROOT);
        if (!lowerType.contains("xml") && !lowerType.startsWith("multipart/")) {
            throw new Mm7Exception("MMSC answered HTTP " + response.statusCode() + " with "
                    + (contentType.isEmpty() ? "no content type" : contentType) + ": " + excerpt(response.body()));
        }

        MimeHeaders headers = new MimeHeaders();
        response.headers().map().forEach((name, values) -> values.forEach(v -> headers.addHeader(name, v)));
        try {
            SOAPMessage reply = Mm7Soap.parse(headers, response.body());
            SOAPBody body = reply.getSOAPBody();
            String xml = Mm7Soap.envelopeXml(reply);

            if (body.hasFault()) {
                SOAPFault fault = body.getFault();
                // MM7 puts the real status in the fault detail (RSErrorRsp)
                String code = Mm7Soap.text(fault, "StatusCode");
                String text = Mm7Soap.text(fault, "StatusText");
                return new SubmitResult(transactionId, response.statusCode(), parseCode(code),
                        text != null ? text : fault.getFaultString(), Mm7Soap.text(fault, "Details"), null, xml);
            }

            Element rsp = Mm7Soap.firstChildElement(body);
            if (rsp == null) {
                throw new Mm7Exception("MMSC answered HTTP " + response.statusCode() + " with an empty SOAP body");
            }
            return new SubmitResult(transactionId, response.statusCode(),
                    parseCode(Mm7Soap.text(rsp, "StatusCode")), Mm7Soap.text(rsp, "StatusText"),
                    Mm7Soap.text(rsp, "Details"), Mm7Soap.text(rsp, "MessageID"), xml);
        } catch (SOAPException | IOException e) {
            throw new Mm7Exception("MMSC answered HTTP " + response.statusCode()
                    + " with a response that is not valid SOAP: " + excerpt(response.body()), e);
        }
    }

    private static int parseCode(String code) {
        if (code == null) {
            return -1;
        }
        try {
            return Integer.parseInt(code.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String excerpt(byte[] body) {
        String s = new String(body, StandardCharsets.UTF_8).strip();
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }
}
