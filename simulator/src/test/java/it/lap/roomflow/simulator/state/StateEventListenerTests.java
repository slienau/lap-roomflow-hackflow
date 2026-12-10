package it.lap.roomflow.simulator.state;

import it.lap.roomflow.simulator.TestcontainersConfiguration;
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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The listener end to end against real Kafka: retries and dead letters (docs/events.md#consumer-rules,
 * rule 4), tested the way booking's RoomEventListenerTests does. Every test uses its own room id as key,
 * so tests never depend on each other's records on the shared topics. Short retry pauses keep the retry
 * tests fast; this class has its own context, and so its own broker, because of the spies.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "simulator.kafka.retry-backoff=PT0.1S")
class StateEventListenerTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String ROOMS_DLT = StateEventListener.ROOMS_TOPIC + ".DLT";
    private static final String BOOKINGS_DLT = StateEventListener.BOOKINGS_TOPIC + ".DLT";
    /** The ids in the contract examples, replaced by fresh ones per test. */
    private static final String EXAMPLE_ROOM_ID = "00000000-0000-4000-a000-000000000101";
    private static final String EXAMPLE_BOOKING_ID = "7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d";

    /** Counts apply attempts: a record that is retried is applied once per attempt. */
    @MockitoSpyBean
    private SimulationState state;

    /** Counts parse attempts: a record that is not retried is parsed exactly once. */
    @MockitoSpyBean
    private JsonMapper jsonMapper;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    private Consumer<String, String> deadLetters;
    private final List<ConsumerRecord<String, String>> deadLettered = new ArrayList<>();

    @BeforeEach
    void subscribeToDeadLetters() {
        Properties overrides = new Properties();
        // A DLT is auto-created by its first dead letter in this broker; refresh metadata quickly to see it.
        overrides.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, "500");
        deadLetters = consumerFactory.createConsumer("test-dlt-reader-" + UUID.randomUUID(), null, null, overrides);
        deadLetters.subscribe(List.of(ROOMS_DLT, BOOKINGS_DLT));
    }

    @AfterEach
    void closeConsumer() {
        deadLetters.close();
    }

    @Test
    void deadLettersInvalidJsonWithoutRetryAndContinues() throws Exception {
        UUID roomId = UUID.randomUUID();
        String valid = contractWithFreshIds("room-created.json", roomId);
        UUID validEventId = jsonMapper.readValue(valid, RoomEvent.class).eventId();

        send(StateEventListener.ROOMS_TOPIC, roomId, "{not json");
        send(StateEventListener.ROOMS_TOPIC, roomId, valid);

        await().atMost(TIMEOUT).until(() -> state.room(roomId).isPresent());
        awaitDeadLetter(roomId);
        assertThat(deadLettered(ROOMS_DLT, roomId)).containsExactly("{not json");
        verify(jsonMapper, times(1)).readValue("{not json", RoomEvent.class);
        // Parsing failed before the state was reached; the valid event behind it was applied once.
        verify(state, times(1)).apply(roomEvent(validEventId));
    }

    @Test
    void deadLettersUnknownEventTypeWithoutRetry() throws Exception {
        UUID roomId = UUID.randomUUID();
        String unknownType = contractWithFreshIds("room-created.json", roomId)
                .replace("ROOM_CREATED", "ROOM_MOVED");

        send(StateEventListener.ROOMS_TOPIC, roomId, unknownType);

        awaitDeadLetter(roomId);
        assertThat(deadLettered(ROOMS_DLT, roomId)).containsExactly(unknownType);
        verify(jsonMapper, times(1)).readValue(unknownType, RoomEvent.class);
        verify(state, never()).apply(any(RoomEvent.class));
        assertThat(state.room(roomId)).isEmpty();
    }

    @Test
    void retriesRoomContractViolationThreeTimesThenDeadLetters() throws Exception {
        UUID roomId = UUID.randomUUID();
        String zeroCapacity = contractWithFreshIds("room-created.json", roomId)
                .replace("\"capacity\": 120", "\"capacity\": 0");
        UUID eventId = jsonMapper.readValue(zeroCapacity, RoomEvent.class).eventId();

        send(StateEventListener.ROOMS_TOPIC, roomId, zeroCapacity);

        awaitDeadLetter(roomId);
        // events.md rule 4 exempts only unparseable JSON from retries.
        verify(state, times(3)).apply(roomEvent(eventId));
        assertThat(deadLettered(ROOMS_DLT, roomId)).containsExactly(zeroCapacity);
        assertThat(state.room(roomId)).isEmpty();
    }

    @Test
    void retriesBookingContractViolationThreeTimesThenDeadLetters() throws Exception {
        UUID roomId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        String endBeforeStart = contractWithFreshIds("booking-created.json", roomId)
                .replace(EXAMPLE_BOOKING_ID, bookingId.toString())
                .replace("2026-12-09T11:30:00Z", "2026-12-09T09:00:00Z");
        UUID eventId = jsonMapper.readValue(endBeforeStart, BookingEvent.class).eventId();

        send(StateEventListener.BOOKINGS_TOPIC, roomId, endBeforeStart);

        awaitDeadLetter(roomId);
        verify(state, times(3)).apply(bookingEvent(eventId));
        assertThat(deadLettered(BOOKINGS_DLT, roomId)).containsExactly(endBeforeStart);
        assertThat(state.booking(bookingId)).isEmpty();
    }

    @Test
    void retriesThreeTimesThenDeadLetters() throws Exception {
        UUID roomId = UUID.randomUUID();
        String json = contractWithFreshIds("room-created.json", roomId);
        UUID eventId = jsonMapper.readValue(json, RoomEvent.class).eventId();
        doThrow(new IllegalStateException("simulated failure")).when(state).apply(roomEvent(eventId));

        send(StateEventListener.ROOMS_TOPIC, roomId, json);

        awaitDeadLetter(roomId);
        verify(state, times(3)).apply(roomEvent(eventId));
        assertThat(deadLettered(ROOMS_DLT, roomId)).containsExactly(json);
        assertThat(state.room(roomId)).isEmpty();
    }

    /** Matches the room event with this id; a typed helper, because {@code apply} is overloaded. */
    private static RoomEvent roomEvent(UUID eventId) {
        return argThat(event -> eventId.equals(event.eventId()));
    }

    private static BookingEvent bookingEvent(UUID eventId) {
        return argThat(event -> eventId.equals(event.eventId()));
    }

    /** The contract example with a fresh eventId and room id, so it cannot collide with other tests' events. */
    private static String contractWithFreshIds(String file, UUID roomId) {
        return SimulationStateTests.contract(file)
                .replaceFirst("\"eventId\": \"[^\"]+\"", "\"eventId\": \"" + UUID.randomUUID() + "\"")
                .replace(EXAMPLE_ROOM_ID, roomId.toString());
    }

    private void send(String topic, UUID roomId, String value) throws Exception {
        kafkaTemplate.send(topic, roomId.toString(), value).get();
    }

    private void awaitDeadLetter(UUID roomId) {
        await().atMost(TIMEOUT).untilAsserted(() -> {
            deadLetters.poll(Duration.ofMillis(200)).forEach(deadLettered::add);
            assertThat(deadLettered.stream().map(ConsumerRecord::key)).contains(roomId.toString());
        });
    }

    private List<String> deadLettered(String dlt, UUID roomId) {
        return deadLettered.stream()
                .filter(record -> dlt.equals(record.topic()) && roomId.toString().equals(record.key()))
                .map(ConsumerRecord::value)
                .toList();
    }
}
