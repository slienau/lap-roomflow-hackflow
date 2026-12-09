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
 * Starts the gateway with CATALOG_URL, BOOKING_URL and ANALYTICS_URL pointing at one {@link EchoStub} each, so each
 * test shows which service a route reaches and what that service sees after prefix stripping (docs/api.md#paths).
 * Runs with AUTH_ENABLED=false, which also shows that the routes work without any token.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationTests {

    static final HttpServer catalogStub = EchoStub.start("catalog");
    static final HttpServer bookingStub = EchoStub.start("booking");
    static final HttpServer analyticsStub = EchoStub.start("analytics");

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void routeTargets(DynamicPropertyRegistry registry) {
        // Routing only; the role rules with auth on are in GatewaySecurityTest.
        registry.add("AUTH_ENABLED", () -> "false");
        registry.add("CATALOG_URL", () -> EchoStub.urlOf(catalogStub));
        registry.add("BOOKING_URL", () -> EchoStub.urlOf(bookingStub));
        registry.add("ANALYTICS_URL", () -> EchoStub.urlOf(analyticsStub));
    }

    @AfterAll
    static void stopStubs() {
        catalogStub.stop(0);
        bookingStub.stop(0);
        analyticsStub.stop(0);
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "GET,    /api/buildings,                                    catalog GET /buildings",
            "POST,   /api/buildings,                                    catalog POST /buildings",
            "GET,    /api/buildings/00000000-0000-4000-a000-0000000000b1, "
                    + "catalog GET /buildings/00000000-0000-4000-a000-0000000000b1",
            "PUT,    /api/buildings/00000000-0000-4000-a000-0000000000b1, "
                    + "catalog PUT /buildings/00000000-0000-4000-a000-0000000000b1",
            "DELETE, /api/buildings/00000000-0000-4000-a000-0000000000b1, "
                    + "catalog DELETE /buildings/00000000-0000-4000-a000-0000000000b1",
            "GET,    /api/rooms,                                        catalog GET /rooms",
            "POST,   /api/rooms,                                        catalog POST /rooms",
            "GET,    /api/rooms/00000000-0000-4000-a000-000000000101,   "
                    + "catalog GET /rooms/00000000-0000-4000-a000-000000000101",
            "PUT,    /api/rooms/00000000-0000-4000-a000-000000000101, "
                    + "catalog PUT /rooms/00000000-0000-4000-a000-000000000101",
            "DELETE, /api/rooms/00000000-0000-4000-a000-000000000101, "
                    + "catalog DELETE /rooms/00000000-0000-4000-a000-000000000101",
            "GET,    /api/bookings,                                     booking GET /bookings",
            "POST,   /api/bookings,                                     booking POST /bookings",
            "GET,    /api/bookings/00000000-0000-4000-a000-000000000201, "
                    + "booking GET /bookings/00000000-0000-4000-a000-000000000201",
            "PUT,    /api/bookings/00000000-0000-4000-a000-000000000201, "
                    + "booking PUT /bookings/00000000-0000-4000-a000-000000000201",
            "DELETE, /api/bookings/00000000-0000-4000-a000-000000000201, "
                    + "booking DELETE /bookings/00000000-0000-4000-a000-000000000201",
            "GET,    /api/analytics/kpis,                               analytics GET /analytics/kpis",
            "GET,    /api/analytics/occupancy,                          analytics GET /analytics/occupancy",
            "GET,    /api/analytics/bookings-per-day?days=14, "
                    + "analytics GET /analytics/bookings-per-day?days=14",
            "GET,    /api/analytics/booked-vs-used?days=7, "
                    + "analytics GET /analytics/booked-vs-used?days=7",
            "GET,    /api/analytics/top-rooms?days=7&limit=5, "
                    + "analytics GET /analytics/top-rooms?days=7&limit=5",
            "GET,    /api/docs/catalog,                                 catalog GET /v3/api-docs",
            "GET,    /api/docs/booking,                                 booking GET /v3/api-docs",
            "GET,    /api/docs/analytics,                               analytics GET /v3/api-docs",
    })
    void routesEveryDocumentedEndpointToItsService(String method, String path, String reached) throws Exception {
        HttpResponse<String> response = send(method, path);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(reached);
    }

    @Test
    void keepsQueryParameters() throws Exception {
        assertThat(send("GET", "/api/rooms?buildingId=b1&minCapacity=20&type=LAB").body())
                .isEqualTo("catalog GET /rooms?buildingId=b1&minCapacity=20&type=LAB");
    }

    @Test
    void keepsBookingFilterQueryParameters() throws Exception {
        String query = "roomId=00000000-0000-4000-a000-000000000101"
                + "&from=2026-12-09T08:00:00Z&to=2026-12-09T18:00:00Z";
        assertThat(send("GET", "/api/bookings?" + query).body()).isEqualTo("booking GET /bookings?" + query);
    }

    @Test
    void sendsForwardedPrefixSoLocationHeadersPointAtTheGateway() throws Exception {
        assertThat(send("GET", "/api/rooms").headers().firstValue("X-Seen-Forwarded-Prefix")).hasValue("/api");
    }

    @Test
    void routesNothingOutsideApiMd() throws Exception {
        assertThat(send("GET", "/api/unknown").statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/docs/simulator").statusCode()).isEqualTo(404);
        assertThat(send("GET", "/rooms").statusCode()).isEqualTo(404);
    }

    @Test
    void withAuthDisabledWritesNeedNoTokenAndTokensAreIgnored() throws Exception {
        assertThat(send("POST", "/api/rooms").body()).isEqualTo("catalog POST /rooms");
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer not-a-jwt")
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.body()).isEqualTo("catalog POST /rooms");
        }
    }

    private HttpResponse<String> send(String method, String path) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .method(method, HttpRequest.BodyPublishers.ofString("{}"))
                            .header("Content-Type", "application/json")
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
