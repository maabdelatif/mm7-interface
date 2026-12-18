package com.abdelama.mm7;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.xml.soap.AttachmentPart;
import jakarta.xml.soap.MimeHeaders;
import jakarta.xml.soap.SOAPMessage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class Mm7ClientTest {

    private static final byte[] GIF = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, (byte) 0x80, 0, 0};

    private FakeMmsc mmsc;
    private Mm7Client client;

    @BeforeEach
    void setUp() throws Exception {
        mmsc = new FakeMmsc();
        client = new Mm7Client(Mm7Config.builder(mmsc.uri())
                .credentials("bulkmms", "s3cret")
                .vaspId("4000")
                .vasId("news")
                .senderAddress("12345")
                .accessNumber("4000")
                .build());
    }

    @AfterEach
    void tearDown() {
        mmsc.close();
    }

    private static MmsMessage sampleMessage() {
        return MmsMessage.builder()
                .to("447700900123")
                .bcc("someone@example.com")
                .subject("Hello")
                .text("Hi there")
                .attach(new Attachment("dot.gif", "image/gif", GIF))
                .build();
    }

    @Test
    void submitSendsAValidSubmitReqAndReadsTheAnswer() throws Exception {
        SubmitResult result = client.submit(sampleMessage());

        assertTrue(result.isSuccess());
        assertEquals(200, result.httpStatus());
        assertEquals(1000, result.statusCode());
        assertEquals("Success", result.statusText());
        assertEquals("msg-42", result.messageId());

        String expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString("bulkmms:s3cret".getBytes(StandardCharsets.UTF_8));
        assertEquals(expectedAuth, mmsc.requestHeaders.getFirst("Authorization"));
        assertNotNull(mmsc.requestHeaders.getFirst("SOAPAction"));
        assertTrue(mmsc.requestHeaders.getFirst("Content-Type").startsWith("multipart/related"));

        SOAPMessage sent = receivedMessage();
        assertEquals(result.transactionId(), Mm7Soap.text(sent.getSOAPHeader(), "TransactionID"));

        Element req = Mm7Soap.firstChildElement(sent.getSOAPBody());
        assertEquals("SubmitReq", req.getLocalName());
        assertEquals(FakeMmsc.NS, req.getNamespaceURI());
        assertEquals(FakeMmsc.NS, ((Element) req.getElementsByTagNameNS("*", "MM7Version").item(0)).getNamespaceURI(),
                "child elements must be in the MM7 namespace");
        assertEquals("6.3.0", Mm7Soap.text(req, "MM7Version"));
        assertEquals("4000", Mm7Soap.text(req, "VASPID"));
        assertEquals("news", Mm7Soap.text(req, "VASID"));
        assertEquals("12345", Mm7Soap.text(req, "SenderAddress"));
        Element recipients = (Element) req.getElementsByTagNameNS("*", "Recipients").item(0);
        assertEquals("447700900123", Mm7Soap.text((Element) recipients.getElementsByTagNameNS("*", "To").item(0),
                "Number"));
        assertEquals("someone@example.com", Mm7Soap.text(
                (Element) recipients.getElementsByTagNameNS("*", "Bcc").item(0), "RFC2822Address"));
        assertEquals("Hello", Mm7Soap.text(req, "Subject"));
        assertEquals("true", Mm7Soap.text(req, "DeliveryReport"));
        assertNull(Mm7Soap.text(req, "ServiceCode"), "unset settings are left out");

        // <Content href="cid:..."> points at a multipart/mixed attachment holding the text and the image
        Element content = (Element) req.getElementsByTagNameNS("*", "Content").item(0);
        String href = content.getAttribute("href");
        assertTrue(href.startsWith("cid:"), href);

        Iterator<AttachmentPart> parts = sent.getAttachments();
        AttachmentPart part = parts.next();
        assertFalse(parts.hasNext(), "all content goes in one attachment");
        assertEquals("<" + href.substring(4) + ">", part.getContentId());
        assertTrue(part.getContentType().startsWith("multipart/mixed"), part.getContentType());

        String multipart = new String(part.getRawContentBytes(), StandardCharsets.UTF_8);
        assertTrue(multipart.contains("Content-Type: text/plain; charset=utf-8"), multipart);
        assertTrue(multipart.contains("Hi there"), multipart);
        assertTrue(multipart.contains("Content-Type: image/gif"), multipart);
        assertTrue(multipart.contains("Content-Location: dot.gif"), multipart);
        assertTrue(multipart.contains(Base64.getMimeEncoder().encodeToString(GIF)), multipart);
    }

    @Test
    void messageWithoutContentHasNoContentElement() throws Exception {
        client.submit(MmsMessage.builder().to("1").subject("Ping").build());

        SOAPMessage sent = receivedMessage();
        assertNull(Mm7Soap.text(sent.getSOAPBody(), "Content"));
        assertEquals(0, sent.countAttachments());
    }

    @Test
    void noAuthorizationHeaderWithoutUsername() throws Exception {
        Mm7Client anonymous = new Mm7Client(Mm7Config.builder(mmsc.uri()).build());
        anonymous.submit(sampleMessage());
        assertNull(mmsc.requestHeaders.getFirst("Authorization"));
    }

    @Test
    void mm7ErrorStatusIsReportedAsFailure() throws Exception {
        mmsc.responseBody = FakeMmsc.submitRsp(2001, "Operation restricted", "");

        SubmitResult result = client.submit(sampleMessage());

        assertFalse(result.isSuccess());
        assertEquals(2001, result.statusCode());
        assertEquals("Operation restricted", result.statusText());
    }

    @Test
    void soapFaultIsReportedWithStatusFromItsDetail() throws Exception {
        mmsc.status = 500;
        mmsc.responseBody = FakeMmsc.fault(4006, "Service unavailable", "Try later");

        SubmitResult result = client.submit(sampleMessage());

        assertFalse(result.isSuccess());
        assertEquals(500, result.httpStatus());
        assertEquals(4006, result.statusCode());
        assertEquals("Service unavailable", result.statusText());
        assertEquals("Try later", result.details());
    }

    @Test
    void nonSoapResponseThrows() {
        mmsc.status = 401;
        mmsc.contentType = "text/html";
        mmsc.responseBody = "<html>Unauthorized</html>";

        Mm7Exception e = assertThrows(Mm7Exception.class, () -> client.submit(sampleMessage()));
        assertTrue(e.getMessage().contains("401"), e.getMessage());
        assertTrue(e.getMessage().contains("Unauthorized"), e.getMessage());
    }

    @Test
    void unreachableMmscThrows() {
        mmsc.close();
        assertThrows(Mm7Exception.class, () -> client.submit(sampleMessage()));
    }

    @Test
    void messageNeedsARecipient() {
        assertThrows(IllegalArgumentException.class, () -> MmsMessage.builder().text("x").build());
        assertThrows(IllegalArgumentException.class, () -> new MmsMessage(List.of(" "), List.of(), List.of(),
                null, "x", List.of()));
    }

    @Test
    void endpointMustBeHttp() {
        assertThrows(IllegalArgumentException.class, () -> Mm7Config.builder(URI.create("file:///etc/passwd")).build());
    }

    private SOAPMessage receivedMessage() throws Exception {
        MimeHeaders headers = new MimeHeaders();
        mmsc.requestHeaders.forEach((k, v) -> v.forEach(value -> headers.addHeader(k, value)));
        return Mm7Soap.parse(headers, mmsc.requestBody);
    }
}
