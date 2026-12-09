package it.lap.roomflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Verifies that Spring Cloud Gateway Server Web MVC forwards {@code text/event-stream}
 * responses on the existing analytics route chunk by chunk without buffering until close,
 * and leaves the downstream HTTP client read timeout unset so idle streams stay open.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AnalyticsStreamPassThroughTest {

    private static final HttpServer STUB_SERVER = startStubServer();
    private static final ExecutorService STUB_EXECUTOR = Executors.newCachedThreadPool();
    private static final AtomicReference<String> LAST_REQUEST_PATH = new AtomicReference<>();
    private static final AtomicReference<CountDownLatch> ALLOW_SECOND_CHUNK = new AtomicReference<>();
    private static final AtomicReference<CountDownLatch> ALLOW_CLOSE = new AtomicReference<>();

    @Value("${local.server.port}")
    int port;

    @Autowired
    Environment environment;

    @DynamicPropertySource
    static void analyticsUpstream(DynamicPropertyRegistry registry) {
        registry.add("ANALYTICS_URL", () -> "http://localhost:" + STUB_SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopStubServer() {
        releaseLatch(ALLOW_SECOND_CHUNK);
        releaseLatch(ALLOW_CLOSE);
        STUB_SERVER.stop(0);
        STUB_EXECUTOR.shutdownNow();
    }

    @Test
    void streamsSignalsChunkByChunkWhileUpstreamRemainsOpen() throws Exception {
        CountDownLatch allowSecondChunk = new CountDownLatch(1);
        CountDownLatch allowClose = new CountDownLatch(1);
        ALLOW_SECOND_CHUNK.set(allowSecondChunk);
        ALLOW_CLOSE.set(allowClose);
        LAST_REQUEST_PATH.set(null);

        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
             ExecutorService readerExecutor = Executors.newSingleThreadExecutor()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/analytics/stream"))
                    .header("Accept", "text/event-stream")
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElse(""))
                    .contains("text/event-stream");
            assertThat(LAST_REQUEST_PATH.get()).isEqualTo("/analytics/stream");

            List<String> received = new CopyOnWriteArrayList<>();
            readerExecutor.submit(() -> readLines(response.body(), received));

            // First chunk must arrive while the upstream handler is still blocked before the second chunk.
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(received).contains(
                            ": connected",
                            "event: bookings-changed",
                            "data: {\"at\":\"2026-12-09T10:15:02Z\"}"));
            assertThat(allowSecondChunk.getCount()).isEqualTo(1);

            // Release the second chunk while keeping the response open until we read it.
            allowSecondChunk.countDown();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(received).contains(
                            ": heartbeat",
                            "event: occupancy-changed",
                            "data: {\"at\":\"2026-12-09T10:15:05Z\"}"));
            assertThat(allowClose.getCount()).isEqualTo(1);

            allowClose.countDown();
            response.body().close();
        } finally {
            allowSecondChunk.countDown();
            allowClose.countDown();
        }
    }

    @Test
    void leavesGatewayHttpClientReadTimeoutUnsetForIdleStreams() {
        assertThat(environment.getProperty("spring.http.clients.read-timeout")).isNull();
        assertThat(environment.getProperty("spring.http.clients.imperative.read-timeout")).isNull();
    }

    private static HttpServer startStubServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(STUB_EXECUTOR);
            server.createContext("/analytics/stream", AnalyticsStreamPassThroughTest::handleStream);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start stub analytics server", e);
        }
    }

    private static void handleStream(HttpExchange exchange) throws IOException {
        LAST_REQUEST_PATH.set(exchange.getRequestURI().getRawPath());
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
        exchange.sendResponseHeaders(200, 0);

        try (OutputStream out = exchange.getResponseBody()) {
            writeChunk(out, ": connected\n\nevent: bookings-changed\ndata: {\"at\":\"2026-12-09T10:15:02Z\"}\n\n");
            awaitLatch(ALLOW_SECOND_CHUNK);
            writeChunk(out, ": heartbeat\n\nevent: occupancy-changed\ndata: {\"at\":\"2026-12-09T10:15:05Z\"}\n\n");
            awaitLatch(ALLOW_CLOSE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void writeChunk(OutputStream out, String payload) throws IOException {
        out.write(payload.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void awaitLatch(AtomicReference<CountDownLatch> latchRef) throws InterruptedException {
        CountDownLatch latch = latchRef.get();
        if (latch != null) {
            latch.await(15, TimeUnit.SECONDS);
        }
    }

    private static void releaseLatch(AtomicReference<CountDownLatch> latchRef) {
        CountDownLatch latch = latchRef.get();
        if (latch != null) {
            latch.countDown();
        }
    }

    private static void readLines(InputStream body, List<String> received) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                received.add(line);
            }
        } catch (IOException ignored) {
            // Stream closed by test cleanup.
        }
    }
}
