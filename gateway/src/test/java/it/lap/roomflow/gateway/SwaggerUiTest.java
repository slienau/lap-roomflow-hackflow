package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Swagger UI at the gateway (docs/api.md#openapi): reachable without a token while AUTH_ENABLED=true, lists the three
 * specs, and the specs it loads point at the gateway's /api prefix and offer a bearer token.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SwaggerUiTest {

    /** What springdoc in a service returns: its internal address as server. */
    static final String SERVICE_SPEC = """
            {"openapi":"3.1.0","info":{"title":"booking","version":"v0"},
             "servers":[{"url":"http://booking-service:8080","description":"Generated server url"}],
             "paths":{"/bookings":{}},"components":{"schemas":{}}}""";

    static final HttpServer specStub = startSpecStub();

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void routeTargets(DynamicPropertyRegistry registry) {
        String url = "http://localhost:" + specStub.getAddress().getPort();
        registry.add("AUTH_ENABLED", () -> "true");
        registry.add("CATALOG_URL", () -> url);
        registry.add("BOOKING_URL", () -> url);
        registry.add("ANALYTICS_URL", () -> url);
    }

    @AfterAll
    static void stopStub() {
        specStub.stop(0);
    }

    @Test
    void swaggerUiOpensWithoutToken() throws Exception {
        HttpResponse<String> redirect = get("/swagger-ui.html");
        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/swagger-ui/index.html"));

        HttpResponse<String> page = get("/swagger-ui/index.html");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("swagger-ui");
    }

    @Test
    void swaggerUiListsTheThreeServiceSpecs() throws Exception {
        HttpResponse<String> config = get("/v3/api-docs/swagger-config");
        assertThat(config.statusCode()).isEqualTo(200);
        JsonNode urls = json.readTree(config.body()).get("urls");
        assertThat(urls.valueStream().map(url -> url.get("name").asString() + " " + url.get("url").asString()))
                .containsExactlyInAnyOrder("catalog /api/docs/catalog", "booking /api/docs/booking",
                        "analytics /api/docs/analytics");
    }

    @Test
    void specPointsAtGatewayAndOffersBearerToken() throws Exception {
        HttpResponse<String> response = get("/api/docs/booking");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode spec = json.readTree(response.body());

        assertThat(spec.at("/servers/0/url").asString()).isEqualTo("/api");
        assertThat(spec.get("servers")).hasSize(1);
        assertThat(spec.at("/components/securitySchemes/bearer/scheme").asString()).isEqualTo("bearer");
        // Optional: reads need no token, so the empty requirement comes first.
        assertThat(spec.get("security").toString()).isEqualTo("[{},{\"bearer\":[]}]");
        // The rest of the spec is passed through unchanged.
        assertThat(spec.at("/info/title").asString()).isEqualTo("booking");
        assertThat(spec.has("paths")).isTrue();
        assertThat(response.headers().firstValueAsLong("Content-Length"))
                .hasValue((long) response.body().getBytes(StandardCharsets.UTF_8).length);
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer startSpecStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/v3/api-docs", exchange -> {
                byte[] body = SERVICE_SPEC.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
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
