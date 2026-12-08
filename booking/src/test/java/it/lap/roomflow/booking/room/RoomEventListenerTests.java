package it.lap.roomflow.booking.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

/**
 * The catalog.rooms listener end to end against real Kafka and PostgreSQL: replication, retries and
 * dead letters (docs/events.md#consumer-rules, rule 4). Every test uses its own room id as key, so tests
 * never depend on each other's records on the shared topic. Short retry pauses keep the retry tests fast;
 * this class has its own context anyway because of the spies.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.kafka.retry-backoff=PT0.1S")
class RoomEventListenerTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String DLT = RoomEventListener.TOPIC + ".DLT";

    @MockitoSpyBean
    private RoomReplicaService service;

    @Autowired
    private RoomReplicaRepository rooms;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    /** Counts parse attempts: a record that is not retried is parsed exactly once. */
    @MockitoSpyBean
    private JsonMapper jsonMapper;

    private Consumer<String, String> deadLetters;
    private final List<ConsumerRecord<String, String>> deadLettered = new ArrayList<>();

    @BeforeEach
    void subscribeToDeadLetters() {
        Properties overrides = new Properties();
        // The DLT is auto-created by the first dead letter in this broker; refresh metadata quickly to see it.
        overrides.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, "500");
        deadLetters = consumerFactory.createConsumer("test-dlt-reader-" + UUID.randomUUID(), null, null, overrides);
        deadLetters.subscribe(List.of(DLT));
    }

    @AfterEach
    void closeConsumer() {
        deadLetters.close();
    }

    @Test
    void replicatesRoomFromTopic() throws Exception {
        UUID roomId = UUID.randomUUID();

        send(roomId, ContractExamples.readWithFreshIds("room-created.json", roomId));

        await().atMost(TIMEOUT).until(() -> rooms.findById(roomId).isPresent());
        assertThat(rooms.findById(roomId).orElseThrow().getCapacity()).isEqualTo(120);
    }

    @Test
    void deadLettersInvalidJsonWithoutRetryAndContinues() throws Exception {
        UUID roomId = UUID.randomUUID();

        send(roomId, "{not json");
        send(roomId, ContractExamples.readWithFreshIds("room-created.json", roomId));

        await().atMost(TIMEOUT).until(() -> rooms.findById(roomId).isPresent());
        awaitDeadLetter(roomId);
        assertThat(deadLetteredValues(roomId)).containsExactly("{not json");
        verify(jsonMapper, times(1)).readValue("{not json", RoomEvent.class);
        // Parsing failed before the service was reached; the valid event behind it was applied once.
        verify(service, times(1)).apply(any());
    }

    @Test
    void deadLettersUnknownRoomTypeWithoutRetry() throws Exception {
        UUID roomId = UUID.randomUUID();
        String unknownType = ContractExamples.readWithFreshIds("room-created.json", roomId)
                .replace("\"LECTURE\"", "\"AUDITORIUM\"");

        send(roomId, unknownType);

        awaitDeadLetter(roomId);
        verify(jsonMapper, times(1)).readValue(unknownType, RoomEvent.class);
        verify(service, never()).apply(any());
        assertThat(rooms.findById(roomId)).isEmpty();
    }

    @Test
    void retriesContractViolationThreeTimesThenDeadLetters() throws Exception {
        UUID roomId = UUID.randomUUID();
        String zeroCapacity = ContractExamples.readWithFreshIds("room-created.json", roomId)
                .replace("\"capacity\": 120", "\"capacity\": 0");
        UUID eventId = jsonMapper.readValue(zeroCapacity, RoomEvent.class).eventId();

        send(roomId, zeroCapacity);

        awaitDeadLetter(roomId);
        // events.md rule 4 exempts only unparseable JSON from retries.
        verify(service, times(3)).apply(argThat(event -> eventId.equals(event.eventId())));
        assertThat(deadLetteredValues(roomId)).containsExactly(zeroCapacity);
        assertThat(rooms.findById(roomId)).isEmpty();
    }

    @Test
    void retriesThreeTimesThenDeadLetters() throws Exception {
        UUID roomId = UUID.randomUUID();
        String json = ContractExamples.readWithFreshIds("room-created.json", roomId);
        UUID eventId = jsonMapper.readValue(json, RoomEvent.class).eventId();
        doThrow(new IllegalStateException("database unavailable"))
                .when(service).apply(argThat(event -> eventId.equals(event.eventId())));

        send(roomId, json);

        awaitDeadLetter(roomId);
        verify(service, times(3)).apply(argThat(event -> eventId.equals(event.eventId())));
        assertThat(deadLetteredValues(roomId)).containsExactly(json);
        assertThat(rooms.findById(roomId)).isEmpty();
    }

    private void send(UUID roomId, String value) throws Exception {
        kafkaTemplate.send(RoomEventListener.TOPIC, roomId.toString(), value).get();
    }

    private void awaitDeadLetter(UUID roomId) {
        await().atMost(TIMEOUT).untilAsserted(() -> {
            deadLetters.poll(Duration.ofMillis(200)).forEach(deadLettered::add);
            assertThat(deadLetteredValues(roomId)).isNotEmpty();
        });
    }

    private List<String> deadLetteredValues(UUID roomId) {
        return deadLettered.stream()
                .filter(record -> roomId.toString().equals(record.key()))
                .map(ConsumerRecord::value)
                .toList();
    }
}
