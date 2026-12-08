package it.lap.roomflow.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts the gateway with CATALOG_URL pointing at a stub server that echoes the path it received,
 * so the test shows what a service sees after prefix stripping.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTests {

    static final HttpServer catalogStub = startEchoStub();

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void routeTargets(DynamicPropertyRegistry registry) {
        registry.add("CATALOG_URL", () -> "http://localhost:" + catalogStub.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() {
        catalogStub.stop(0);
    }

    @Test
    void contextLoads() {
    }

    @Test
    void stripsApiPrefix() throws Exception {
        assertThat(get("/api/rooms")).isEqualTo("/rooms");
    }

    @Test
    void mapsDocsRouteToOpenApiPath() throws Exception {
        assertThat(get("/api/docs/catalog")).isEqualTo("/v3/api-docs");
    }

    private String get(String path) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }

    private static HttpServer startEchoStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = exchange.getRequestURI().getPath().getBytes(StandardCharsets.UTF_8);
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
}
