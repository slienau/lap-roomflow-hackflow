package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Every route target points at a port nobody listens on, like a service that is down or restarting. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UnavailableServiceTest {

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void routeTargets(DynamicPropertyRegistry registry) {
        String down = "http://localhost:" + freePort();
        registry.add("CATALOG_URL", () -> down);
        registry.add("BOOKING_URL", () -> down);
        registry.add("ANALYTICS_URL", () -> down);
    }

    @Test
    void answers503ProblemDetailsWhenTheServiceIsDown() throws Exception {
        HttpResponse<String> response = get("/api/bookings");

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                .contains("\"status\":503")
                .contains("\"title\":\"Service Unavailable\"")
                .contains("\"instance\":\"/api/bookings\"");
    }

    @Test
    void answers503ForDocsRoutesToo() throws Exception {
        assertThat(get("/api/docs/catalog").statusCode()).isEqualTo(503);
    }

    @Test
    void answers503ProblemDetailsForAnalyticsStreamWhenAnalyticsIsDown() throws Exception {
        HttpResponse<String> sseAcceptResponse = get("/api/analytics/stream", "text/event-stream");
        assertThat(sseAcceptResponse.statusCode()).isEqualTo(503);
        assertThat(sseAcceptResponse.headers().firstValue("Content-Type"))
                .hasValue("application/problem+json");
        assertThat(sseAcceptResponse.body())
                .contains("\"status\":503")
                .contains("\"title\":\"Service Unavailable\"")
                .contains("\"instance\":\"/api/analytics/stream\"");

        HttpResponse<String> plainResponse = get("/api/analytics/stream");
        assertThat(plainResponse.statusCode()).isEqualTo(503);
        assertThat(plainResponse.headers().firstValue("Content-Type"))
                .hasValue("application/problem+json");
    }

    @Test
    void unknownPathsStay404() throws Exception {
        assertThat(get("/api/unknown").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return get(path, null);
    }

    private HttpResponse<String> get(String path, String acceptHeader) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            if (acceptHeader != null) {
                builder.header("Accept", acceptHeader);
            }
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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
