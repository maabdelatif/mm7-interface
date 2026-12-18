package com.abdelama.mm7;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** A tiny HTTP server that records one request and replies with a canned response. */
final class FakeMmsc implements AutoCloseable {

    static final String NS = Mm7Config.DEFAULT_NAMESPACE;

    private final HttpServer server;
    volatile int status = 200;
    volatile String contentType = "text/xml; charset=utf-8";
    volatile String responseBody = submitRsp(1000, "Success", "msg-42");

    volatile Headers requestHeaders;
    volatile byte[] requestBody;

    FakeMmsc() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/mm7", exchange -> {
            try (exchange; InputStream in = exchange.getRequestBody()) {
                requestHeaders = exchange.getRequestHeaders();
                requestBody = in.readAllBytes();
                byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.sendResponseHeaders(status, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        });
        server.start();
    }

    URI uri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mm7");
    }

    @Override
    public void close() {
        server.stop(0);
    }

    static String submitRsp(int code, String text, String messageId) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <env:Envelope xmlns:env="http://schemas.xmlsoap.org/soap/envelope/">
                  <env:Header><mm7:TransactionID xmlns:mm7="%1$s" env:mustUnderstand="1">tx</mm7:TransactionID></env:Header>
                  <env:Body>
                    <SubmitRsp xmlns="%1$s">
                      <MM7Version>6.3.0</MM7Version>
                      <Status><StatusCode>%2$d</StatusCode><StatusText>%3$s</StatusText></Status>
                      <MessageID>%4$s</MessageID>
                    </SubmitRsp>
                  </env:Body>
                </env:Envelope>
                """.formatted(NS, code, text, messageId);
    }

    static String fault(int code, String text, String details) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <env:Envelope xmlns:env="http://schemas.xmlsoap.org/soap/envelope/">
                  <env:Body>
                    <env:Fault>
                      <faultcode>env:Client</faultcode>
                      <faultstring>Client error</faultstring>
                      <detail>
                        <RSErrorRsp xmlns="%1$s">
                          <MM7Version>6.3.0</MM7Version>
                          <Status><StatusCode>%2$d</StatusCode><StatusText>%3$s</StatusText><Details>%4$s</Details></Status>
                        </RSErrorRsp>
                      </detail>
                    </env:Fault>
                  </env:Body>
                </env:Envelope>
                """.formatted(NS, code, text, details);
    }
}
