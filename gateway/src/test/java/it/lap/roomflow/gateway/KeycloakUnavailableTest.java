package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Keycloak is down (nobody listens on KEYCLOAK_URL): the gateway still starts and serves reads, because it fetches
 * the signing keys only when it checks the first token; a write with a token answers 503, not 500.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeycloakUnavailableTest {

    static final HttpServer catalogStub = EchoStub.start("catalog");
    // Only signs tokens here; the gateway looks for the keys at a port nobody listens on.
    static final FakeKeycloak keycloak = new FakeKeycloak();

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("AUTH_ENABLED", () -> "true");
        registry.add("KEYCLOAK_URL", () -> "http://localhost:" + freePort());
        registry.add("KEYCLOAK_PUBLIC_URL", () -> FakeKeycloak.PUBLIC_URL);
        registry.add("CATALOG_URL", () -> EchoStub.urlOf(catalogStub));
    }

    @AfterAll
    static void stopStubs() {
        catalogStub.stop(0);
        keycloak.stop();
    }

    @Test
    void readsStillWork() throws Exception {
        assertThat(send("GET", "/api/rooms", null).statusCode()).isEqualTo(200);
    }

    @Test
    void writeWithTokenIs503ProblemDetails() throws Exception {
        HttpResponse<String> response = send("POST", "/api/rooms", keycloak.token("demo-admin", "admin"));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                .contains("\"status\":503")
                .contains("Keycloak");
    }

    @Test
    void writeWithoutTokenIsStill401() throws Exception {
        assertThat(send("POST", "/api/rooms", null).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> send(String method, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.ofString("{}"))
                .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
