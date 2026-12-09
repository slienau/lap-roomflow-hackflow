package it.lap.roomflow.catalog.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.catalog.TestcontainersConfiguration;
import it.lap.roomflow.catalog.outbox.OutboxEvent;
import it.lap.roomflow.catalog.outbox.OutboxRelay;
import it.lap.roomflow.catalog.outbox.OutboxRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The seed migration (V4) creates 2 buildings and 12 rooms and publishes one ROOM_CREATED per room, once. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SeedDataTest {

    private static final String MAIN_BUILDING = "00000000-0000-4000-a000-0000000000b1";
    private static final String LAB_BUILDING = "00000000-0000-4000-a000-0000000000b2";
    private static final List<String> SEED_ROOMS = IntStream.rangeClosed(101, 112)
            .mapToObj(n -> "00000000-0000-4000-a000-000000000" + n).toList();

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private OutboxRepository outbox;

    @Autowired
    private Flyway flyway;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private JsonMapper json;

    @Test
    void seedsTwoBuildingsAndTwelveRoomsOfEveryType() {
        assertThat(mvc.get().uri("/buildings/{id}", MAIN_BUILDING)).hasStatusOk()
                .bodyJson().extractingPath("$.name").isEqualTo("Main Building");
        assertThat(mvc.get().uri("/buildings/{id}", LAB_BUILDING)).hasStatusOk()
                .bodyJson().extractingPath("$.name").isEqualTo("Lab Building");

        List<String> types = new ArrayList<>();
        for (String id : SEED_ROOMS) {
            types.add(JsonPath.read(body(mvc.get().uri("/rooms/{id}", id)), "$.type"));
        }
        assertThat(types).filteredOn("LECTURE"::equals).hasSize(2);
        assertThat(types).filteredOn("LAB"::equals).hasSize(4);
        assertThat(types).filteredOn("MEETING"::equals).hasSize(6);
    }

    @Test
    void publishesOneRoomCreatedPerSeedRoomMatchingTheRoomAndTheContract() throws IOException {
        List<ConsumerRecord<String, String>> events = readSeedEvents();

        assertThat(events).extracting(ConsumerRecord::key).containsExactlyInAnyOrderElementsOf(SEED_ROOMS);
        JsonNode example = json.readTree(Files.readString(Path.of("..", "contracts", "events", "room-created.json")));
        for (ConsumerRecord<String, String> event : events) {
            JsonNode published = json.readTree(event.value());
            assertThat(published.get("eventType").asString()).isEqualTo("ROOM_CREATED");
            assertThat(fieldPaths(published, "")).isEqualTo(fieldPaths(example, ""));
            // The snapshot is the room as the API returns it.
            JsonNode room = json.readTree(body(mvc.get().uri("/rooms/{id}", event.key())));
            assertThat(published.get("room")).isEqualTo(room);
        }
        // Room 101 is the room of the contract example.
        JsonNode room101 = json.readTree(events.stream()
                .filter(e -> e.key().equals(SEED_ROOMS.getFirst())).findFirst().orElseThrow().value());
        assertThat(room101.get("room")).isEqualTo(example.get("room"));
    }

    /**
     * A restart publishes no seed event again: Flyway does not run V4 a second time, the relay has marked the
     * 12 seed rows sent, and another relay run sends nothing (catalog.md#acceptance-criteria).
     */
    @Test
    void restartPublishesNoSeedEventAgain() {
        readSeedEvents();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(seedRows())
                .hasSize(SEED_ROOMS.size())
                .allSatisfy(row -> assertThat(row.getSentAt()).isPresent()));

        assertThat(flyway.migrate().migrationsExecuted).isZero();
        relay.publishPending();

        assertThat(seedRows()).hasSize(SEED_ROOMS.size());
        assertThat(readSeedEvents()).hasSize(SEED_ROOMS.size());
    }

    private List<OutboxEvent> seedRows() {
        return outbox.findAll().stream().filter(row -> SEED_ROOMS.contains(row.getEventKey())).toList();
    }

    private List<ConsumerRecord<String, String>> readSeedEvents() {
        Properties earliest = new Properties();
        earliest.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        List<ConsumerRecord<String, String>> seed = new ArrayList<>();
        try (Consumer<String, String> consumer =
                     consumerFactory.createConsumer("seed-test-" + UUID.randomUUID(), null, null, earliest)) {
            consumer.subscribe(List.of(RoomEvent.TOPIC));
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (SEED_ROOMS.contains(r.key())) {
                        seed.add(r);
                    }
                });
                assertThat(seed).hasSize(SEED_ROOMS.size());
            });
            consumer.poll(Duration.ofSeconds(1)).forEach(r -> {
                if (SEED_ROOMS.contains(r.key())) {
                    seed.add(r);
                }
            });
        }
        return seed;
    }

    private static String body(MockMvcTester.MockMvcRequestBuilder request) {
        try {
            return request.exchange().getResponse().getContentAsString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Every field path with its JSON type, e.g. "room.capacity:NUMBER", to compare against an example. */
    private static Set<String> fieldPaths(JsonNode node, String prefix) {
        Set<String> paths = new TreeSet<>();
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            String path = prefix + field.getKey();
            paths.add(path + ":" + field.getValue().getNodeType());
            if (field.getValue().isObject()) {
                paths.addAll(fieldPaths(field.getValue(), path + "."));
            }
        }
        return paths;
    }
}
