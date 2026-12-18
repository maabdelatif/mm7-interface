package com.abdelama.mm7;

import jakarta.xml.soap.MessageFactory;
import jakarta.xml.soap.MimeHeaders;
import jakarta.xml.soap.SOAPConstants;
import jakarta.xml.soap.SOAPElement;
import jakarta.xml.soap.SOAPException;
import jakarta.xml.soap.SOAPMessage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import javax.xml.namespace.QName;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** SOAP and MIME helpers shared by {@link Mm7Client} and {@link Mm7Listener}. */
final class Mm7Soap {

    private Mm7Soap() {
    }

    static SOAPMessage newMessage() throws SOAPException {
        SOAPMessage message = MessageFactory.newInstance(SOAPConstants.SOAP_1_1_PROTOCOL).createMessage();
        message.setProperty(SOAPMessage.WRITE_XML_DECLARATION, "true");
        message.setProperty(SOAPMessage.CHARACTER_SET_ENCODING, "utf-8");
        return message;
    }

    static SOAPMessage parse(MimeHeaders headers, byte[] body) throws SOAPException, IOException {
        return MessageFactory.newInstance(SOAPConstants.SOAP_1_1_PROTOCOL)
                .createMessage(headers, new ByteArrayInputStream(body));
    }

    /** Add a child element in the same namespace as its parent. */
    static SOAPElement add(SOAPElement parent, String localName) throws SOAPException {
        return parent.addChildElement(new QName(parent.getNamespaceURI(), localName));
    }

    static void add(SOAPElement parent, String localName, String text) throws SOAPException {
        add(parent, localName).addTextNode(text);
    }

    /** Add an address as {@code <Number>} or, if it contains {@code @}, as {@code <RFC2822Address>}. */
    static void addAddress(SOAPElement parent, String address) throws SOAPException {
        add(parent, address.contains("@") ? "RFC2822Address" : "Number", address.trim());
    }

    /** Text of the first descendant element with this local name, in any namespace or none. */
    static String text(Element root, String localName) {
        NodeList nodes = root.getElementsByTagNameNS("*", localName);
        if (nodes.getLength() == 0) {
            nodes = root.getElementsByTagName(localName);
        }
        if (nodes.getLength() == 0) {
            return null;
        }
        String value = nodes.item(0).getTextContent();
        return value == null ? null : value.trim();
    }

    /** First child element of a node, or {@code null}. */
    static Element firstChildElement(Node parent) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                return e;
            }
        }
        return null;
    }

    static String localName(Node node) {
        return node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
    }

    /** The SOAP envelope as indented XML (attachments left out), for logging. */
    static String envelopeXml(SOAPMessage message) {
        try {
            Transformer t = TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(OutputKeys.INDENT, "yes");
            t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            StringWriter out = new StringWriter();
            t.transform(message.getSOAPPart().getContent(), new StreamResult(out));
            return out.toString();
        } catch (SOAPException | TransformerException e) {
            return "<unprintable SOAP envelope: " + e + ">";
        }
    }

    static String headerValue(MimeHeaders headers, String name) {
        String[] values = headers.getHeader(name);
        return values == null || values.length == 0 ? null : values[0];
    }

    static String newContentId(String label) {
        return label + "." + UUID.randomUUID() + "@mm7";
    }

    /** Make a value safe to put in a MIME header. */
    static String headerSafe(String value) {
        return value.replaceAll("[\\r\\n\"]", "_");
    }

    /** A {@code multipart/mixed} body built from parts. */
    record Multipart(String contentType, byte[] body) {
    }

    /**
     * Encode text and attachments as one {@code multipart/mixed} body. This is the form MM7 expects for the
     * message content, referenced from {@code <Content href="cid:...">}.
     */
    static Multipart multipart(String text, Iterable<Attachment> attachments) {
        String boundary = "----=_MM7_" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (text != null && !text.isEmpty()) {
            writePart(out, boundary, "text/plain; charset=utf-8", "text.txt", "8bit",
                    text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        for (Attachment a : attachments) {
            writePart(out, boundary, a.contentType(), a.name(), "base64",
                    Base64.getMimeEncoder().encode(a.data()));
        }
        write(out, "--" + boundary + "--\r\n");
        return new Multipart("multipart/mixed; boundary=\"" + boundary + "\"", out.toByteArray());
    }

    private static void writePart(ByteArrayOutputStream out, String boundary, String contentType, String name,
                                  String transferEncoding, byte[] encodedBody) {
        write(out, "--" + boundary + "\r\n"
                + "Content-Type: " + headerSafe(contentType) + "\r\n"
                + "Content-ID: <" + newContentId("part") + ">\r\n"
                + "Content-Location: " + headerSafe(name) + "\r\n"
                + "Content-Transfer-Encoding: " + transferEncoding + "\r\n"
                + "\r\n");
        out.writeBytes(encodedBody);
        write(out, "\r\n");
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
    }
}
