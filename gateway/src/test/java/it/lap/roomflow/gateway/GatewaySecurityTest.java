package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The role rules of docs/services/keycloak.md with AUTH_ENABLED=true: reads are public, catalog writes need
 * {@code admin}, booking writes {@code user} or {@code admin}; 401 without a valid token, 403 with the wrong role,
 * both as Problem Details. Tokens are signed by {@link FakeKeycloak}, whose signing keys the gateway fetches over
 * HTTP like it does from the real Keycloak.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityTest {

    static final HttpServer catalogStub = EchoStub.start("catalog");
    static final HttpServer bookingStub = EchoStub.start("booking");
    static final HttpServer analyticsStub = EchoStub.start("analytics");
    static final FakeKeycloak keycloak = new FakeKeycloak();

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("AUTH_ENABLED", () -> "true");
        registry.add("KEYCLOAK_URL", keycloak::url);
        registry.add("KEYCLOAK_PUBLIC_URL", () -> FakeKeycloak.PUBLIC_URL);
        registry.add("CATALOG_URL", () -> EchoStub.urlOf(catalogStub));
        registry.add("BOOKING_URL", () -> EchoStub.urlOf(bookingStub));
        registry.add("ANALYTICS_URL", () -> EchoStub.urlOf(analyticsStub));
    }

    @AfterAll
    static void stopStubs() {
        catalogStub.stop(0);
        bookingStub.stop(0);
        analyticsStub.stop(0);
        keycloak.stop();
    }

    // --- the acceptance criterion of #40 ---------------------------------------------------------------------

    @Test
    void readsWorkWithoutToken() throws Exception {
        HttpResponse<String> response = send("GET", "/api/rooms", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("catalog GET /rooms");
    }

    @Test
    void roomCreationWithoutTokenIs401ProblemDetails() throws Exception {
        HttpResponse<String> response = send("POST", "/api/rooms", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                value -> assertThat(value).startsWith("Bearer"));
        assertThat(response.body())
                .contains("\"status\":401")
                .contains("\"title\":\"Unauthorized\"")
                .contains("\"instance\":\"/api/rooms\"");
    }

    @Test
    void roomCreationAsUserIs403ProblemDetails() throws Exception {
        HttpResponse<String> response = send("POST", "/api/rooms", keycloak.token("demo-user", "user"));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                .contains("\"status\":403")
                .contains("\"title\":\"Forbidden\"")
                .contains("\"instance\":\"/api/rooms\"");
    }

    @Test
    void roomCreationAsAdminReachesCatalog() throws Exception {
        HttpResponse<String> response = send("POST", "/api/rooms", keycloak.token("demo-admin", "admin"));

        // The stub answers 200; the real catalog answers 201 Created.
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("catalog POST /rooms");
    }

    // --- every route and method -------------------------------------------------------------------------------

    @ParameterizedTest(name = "GET {0} needs no token")
    @CsvSource({
            "/api/buildings", "/api/buildings/00000000-0000-4000-a000-0000000000b1", "/api/rooms",
            "/api/rooms/00000000-0000-4000-a000-000000000101", "/api/bookings",
            "/api/bookings/00000000-0000-4000-a000-000000000201", "/api/analytics/kpis", "/api/analytics/occupancy",
            "/api/docs/catalog", "/api/docs/booking", "/api/docs/analytics", "/actuator/health",
    })
    void everyReadIsPublic(String path) throws Exception {
        assertThat(send("GET", path, null).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest(name = "{0} {1}: no token 401, user 403, admin passes")
    @CsvSource({
            "POST,   /api/buildings",
            "PUT,    /api/buildings/00000000-0000-4000-a000-0000000000b1",
            "DELETE, /api/buildings/00000000-0000-4000-a000-0000000000b1",
            "POST,   /api/rooms",
            "PUT,    /api/rooms/00000000-0000-4000-a000-000000000101",
            "DELETE, /api/rooms/00000000-0000-4000-a000-000000000101",
    })
    void catalogWritesNeedAdmin(String method, String path) throws Exception {
        assertThat(send(method, path, null).statusCode()).isEqualTo(401);
        assertThat(send(method, path, keycloak.token("demo-user", "user")).statusCode()).isEqualTo(403);
        HttpResponse<String> asAdmin = send(method, path, keycloak.token("demo-admin", "admin"));
        assertThat(asAdmin.statusCode()).isEqualTo(200);
        assertThat(asAdmin.body()).isEqualTo("catalog " + method + " " + path.substring("/api".length()));
    }

    @ParameterizedTest(name = "{0} {1}: no token 401, no role 403, user and admin pass")
    @CsvSource({
            "POST,   /api/bookings",
            "PUT,    /api/bookings/00000000-0000-4000-a000-000000000201",
            "DELETE, /api/bookings/00000000-0000-4000-a000-000000000201",
    })
    void bookingWritesNeedUserOrAdmin(String method, String path) throws Exception {
        String reached = "booking " + method + " " + path.substring("/api".length());

        assertThat(send(method, path, null).statusCode()).isEqualTo(401);
        assertThat(send(method, path, keycloak.token("no-roles")).statusCode()).isEqualTo(403);
        assertThat(send(method, path, keycloak.token("demo-user", "user")).body()).isEqualTo(reached);
        assertThat(send(method, path, keycloak.token("demo-admin", "admin")).body()).isEqualTo(reached);
    }

    // --- invalid tokens ---------------------------------------------------------------------------------------

    @Test
    void expiredTokenIs401() throws Exception {
        HttpResponse<String> response = send("POST", "/api/rooms", keycloak.expiredToken("demo-admin", "admin"));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("invalid or expired");
    }

    @Test
    void tokenFromAnotherIssuerIs401() throws Exception {
        String token = keycloak.tokenWithIssuer("http://keycloak:8080/realms/roomflow", "demo-admin", "admin");
        assertThat(send("POST", "/api/rooms", token).statusCode()).isEqualTo(401);
    }

    @Test
    void tokenSignedWithAnotherKeyIs401() throws Exception {
        assertThat(send("POST", "/api/rooms", keycloak.foreignToken("demo-admin", "admin")).statusCode())
                .isEqualTo(401);
    }

    @Test
    void malformedTokenIs401() throws Exception {
        assertThat(send("POST", "/api/rooms", "not-a-jwt").statusCode()).isEqualTo(401);
    }

    // --- nothing else changes ---------------------------------------------------------------------------------

    @Test
    void unknownPathsStay404() throws Exception {
        assertThat(send("GET", "/api/unknown", null).statusCode()).isEqualTo(404);
    }

    @Test
    void writesToUnknownPathsNeedAToken() throws Exception {
        assertThat(send("POST", "/api/unknown", null).statusCode()).isEqualTo(401);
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
}
