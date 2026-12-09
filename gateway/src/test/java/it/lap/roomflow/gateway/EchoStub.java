package it.lap.roomflow.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Stands in for a service behind the gateway. It answers with its own name, the method and the path it received,
 * so a test shows which service a route reaches and what that service sees after prefix stripping.
 */
final class EchoStub {

    private EchoStub() {
    }

    static HttpServer start(String service) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                URI uri = exchange.getRequestURI();
                // Decoded query: the gateway may re-encode characters such as ':' (%3A); the service decodes them.
                String seen = service + " " + exchange.getRequestMethod() + " " + uri.getPath()
                        + (uri.getQuery() == null ? "" : "?" + uri.getQuery());
                byte[] body = seen.getBytes(StandardCharsets.UTF_8);
                String prefix = exchange.getRequestHeaders().getFirst("X-Forwarded-Prefix");
                if (prefix != null) {
                    exchange.getResponseHeaders().add("X-Seen-Forwarded-Prefix", prefix);
                }
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String urlOf(HttpServer stub) {
        return "http://localhost:" + stub.getAddress().getPort();
    }
}
