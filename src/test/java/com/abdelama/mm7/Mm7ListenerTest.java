package com.abdelama.mm7;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.xml.soap.MimeHeaders;
import jakarta.xml.soap.SOAPMessage;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class Mm7ListenerTest {

    private static final String DELIVERY_REPORT = """
            <?xml version="1.0" encoding="UTF-8"?>
            <env:Envelope xmlns:env="http://schemas.xmlsoap.org/soap/envelope/">
              <env:Header>
                <mm7:TransactionID xmlns:mm7="%1$s" env:mustUnderstand="1">tx-7</mm7:TransactionID>
              </env:Header>
              <env:Body>
                <DeliveryReportReq xmlns="%1$s">
                  <MM7Version>6.3.0</MM7Version>
                  <MMSRelayServerID>mmsc-1</MMSRelayServerID>
                  <MessageID>msg-42</MessageID>
                  <Recipient><Number>447700900123</Number></Recipient>
                  <Sender><Number>12345</Number></Sender>
                  <Date>2026-12-18T10:00:00Z</Date>
                  <MMStatus>Retrieved</MMStatus>
                </DeliveryReportReq>
              </env:Body>
            </env:Envelope>
            """.formatted(Mm7Config.DEFAULT_NAMESPACE);

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void acknowledgesDeliveryReportsAndPassesThemOn() throws Exception {
        BlockingQueue<Mm7Listener.Request> received = new ArrayBlockingQueue<>(1);
        try (Mm7Listener listener = start(received::add)) {
            HttpResponse<byte[]> response = post(listener, DELIVERY_REPORT);

            Mm7Listener.Request request = received.poll(5, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("DeliveryReportReq", request.type());
            assertEquals("tx-7", request.transactionId());
            assertEquals("msg-42", request.fields().get("MessageID"));
            assertEquals("Retrieved", request.fields().get("MMStatus"));
            assertEquals("447700900123", request.fields().get("Recipient/Number"));
            assertEquals("12345", request.fields().get("Sender/Number"));

            assertEquals(200, response.statusCode());
            SOAPMessage reply = parse(response);
            Element rsp = Mm7Soap.firstChildElement(reply.getSOAPBody());
            assertEquals("DeliveryReportRsp", rsp.getLocalName());
            assertEquals(Mm7Config.DEFAULT_NAMESPACE, rsp.getNamespaceURI());
            assertEquals("1000", Mm7Soap.text(rsp, "StatusCode"));
            assertEquals("tx-7", Mm7Soap.text(reply.getSOAPHeader(), "TransactionID"));
        }
    }

    @Test
    void handlerFailureIsReportedAsAServerFault() throws Exception {
        try (Mm7Listener listener = start(r -> {
            throw new IllegalStateException("database down");
        })) {
            HttpResponse<byte[]> response = post(listener, DELIVERY_REPORT);

            assertEquals(500, response.statusCode());
            SOAPMessage reply = parse(response);
            assertTrue(reply.getSOAPBody().hasFault());
            assertEquals("3000", Mm7Soap.text(reply.getSOAPBody(), "StatusCode"));
        }
    }

    @Test
    void garbageIsReportedAsAClientFault() throws Exception {
        try (Mm7Listener listener = start(r -> { })) {
            HttpResponse<byte[]> response = post(listener, "not xml");

            assertEquals(500, response.statusCode());
            SOAPMessage reply = parse(response);
            assertTrue(reply.getSOAPBody().hasFault());
            assertEquals("2007", Mm7Soap.text(reply.getSOAPBody(), "StatusCode"));
        }
    }

    @Test
    void onlyPostIsAllowed() throws Exception {
        try (Mm7Listener listener = start(r -> { })) {
            HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(uri(listener)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(405, response.statusCode());
        }
    }

    private static Mm7Listener start(Consumer<Mm7Listener.Request> handler) throws Exception {
        return Mm7Listener.start(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), handler);
    }

    private static URI uri(Mm7Listener listener) {
        return URI.create("http://127.0.0.1:" + listener.port() + "/");
    }

    private HttpResponse<byte[]> post(Mm7Listener listener, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(listener))
                        .header("Content-Type", "text/xml; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static SOAPMessage parse(HttpResponse<byte[]> response) throws Exception {
        MimeHeaders headers = new MimeHeaders();
        response.headers().map().forEach((k, v) -> v.forEach(value -> headers.addHeader(k, value)));
        return Mm7Soap.parse(headers, response.body());
    }
}
