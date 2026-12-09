package it.lap.roomflow.catalog.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.catalog.TestcontainersConfiguration;
import it.lap.roomflow.catalog.outbox.OutboxRepository;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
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
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Room changes reach catalog.rooms through the outbox: one event each, key = roomId, shaped like the contract. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RoomEventsTest {

    private static final Path CONTRACTS = Path.of("..", "contracts", "events");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private OutboxRepository outbox;

    @Autowired
    private JsonMapper json;

    private Consumer<String, String> consumer;

    private final List<ConsumerRecord<String, String>> received = new ArrayList<>();

    private String buildingId;

    @BeforeEach
    void subscribe() {
        // A new group per test that starts at the beginning, so it sees everything published so far.
        Properties earliest = new Properties();
        earliest.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumer = consumerFactory.createConsumer("room-events-test-" + UUID.randomUUID(), null, null, earliest);
        consumer.subscribe(List.of(RoomEvent.TOPIC));
        buildingId = idOf(post("/buildings", """
                { "name": "Event Test Building", "address": "Via Roma 9" }"""));
    }

    @AfterEach
    void close() {
        consumer.close();
    }

    @Test
    void publishesOneEventPerChangeKeyedByRoomId() {
        String roomId = idOf(post("/rooms", room("E-101", 120, "LECTURE", "[\"projector\"]")));
        assertThat(put("/rooms/" + roomId, room("E-101", 100, "LECTURE", "[]"))).hasStatusOk();
        assertThat(mvc.delete().uri("/rooms/{id}", roomId)).hasStatus(HttpStatus.NO_CONTENT);

        List<ConsumerRecord<String, String>> events = awaitEvents(roomId, 3);

        assertThat(events).extracting(r -> JsonPath.<String>read(r.value(), "$.eventType"))
                .containsExactly("ROOM_CREATED", "ROOM_UPDATED", "ROOM_DELETED");
        assertThat(events).extracting(ConsumerRecord::key).containsOnly(roomId);
        assertThat(events).extracting(r -> JsonPath.<String>read(r.value(), "$.eventId")).doesNotHaveDuplicates();
        // Snapshots: after the update the capacity is 100; the delete carries the last known state.
        assertThat(events).extracting(r -> JsonPath.<Integer>read(r.value(), "$.room.capacity"))
                .containsExactly(120, 100, 100);
        assertThat(JsonPath.<String>read(events.get(0).value(), "$.room.buildingId")).isEqualTo(buildingId);
        assertThat(JsonPath.<String>read(events.get(0).value(), "$.timestamp")).endsWith("Z");

        // Exactly one each: nothing else arrives, and the outbox has no unsent row left.
        pollFor(Duration.ofSeconds(2));
        assertThat(eventsFor(roomId)).hasSize(3);
        assertThat(outbox.findTop100BySentAtIsNullOrderByIdAsc()).isEmpty();
    }

    @Test
    void rejectedChangesPublishNothing() {
        String roomId = idOf(post("/rooms", room("E-201", 10, "MEETING", "[]")));
        post("/rooms", room("E-202", 10, "MEETING", "[]"));

        assertThat(put("/rooms/" + roomId, room("E-202", 10, "MEETING", "[]"))).hasStatus(HttpStatus.CONFLICT);
        assertThat(put("/rooms/" + roomId, room("E-201", 0, "MEETING", "[]"))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.delete().uri("/rooms/{id}", UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);

        awaitEvents(roomId, 1);
        pollFor(Duration.ofSeconds(2));
        assertThat(eventsFor(roomId)).hasSize(1);
    }

    @Test
    void eventsHaveTheFieldsOfTheContractExamples() throws IOException {
        String roomId = idOf(post("/rooms", room("E-301", 30, "LAB", "[\"whiteboard\"]")));
        assertThat(put("/rooms/" + roomId, room("E-301", 25, "LAB", "[]"))).hasStatusOk();
        assertThat(mvc.delete().uri("/rooms/{id}", roomId)).hasStatus(HttpStatus.NO_CONTENT);

        List<ConsumerRecord<String, String>> events = awaitEvents(roomId, 3);

        Map<String, String> examples = Map.of(
                "ROOM_CREATED", "room-created.json",
                "ROOM_UPDATED", "room-updated.json",
                "ROOM_DELETED", "room-deleted.json");
        for (ConsumerRecord<String, String> event : events) {
            JsonNode published = json.readTree(event.value());
            JsonNode example = json.readTree(Files.readString(
                    CONTRACTS.resolve(examples.get(published.get("eventType").asString()))));
            assertThat(fieldPaths(published, "")).isEqualTo(fieldPaths(example, ""));
        }
    }

    private List<ConsumerRecord<String, String>> awaitEvents(String roomId, int count) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            pollFor(Duration.ofMillis(200));
            assertThat(eventsFor(roomId)).hasSize(count);
        });
        return eventsFor(roomId);
    }

    private void pollFor(Duration duration) {
        consumer.poll(duration).forEach(received::add);
    }

    private List<ConsumerRecord<String, String>> eventsFor(String roomId) {
        return received.stream().filter(r -> roomId.equals(r.key())).toList();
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

    private String room(String name, int capacity, String type, String equipment) {
        return """
                { "buildingId": "%s", "name": "%s", "capacity": %d, "type": "%s", "equipment": %s }"""
                .formatted(buildingId, name, capacity, type, equipment);
    }

    private MvcTestResult post(String uri, String body) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private MvcTestResult put(String uri, String body) {
        return mvc.put().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private static String idOf(MvcTestResult result) {
        try {
            return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
