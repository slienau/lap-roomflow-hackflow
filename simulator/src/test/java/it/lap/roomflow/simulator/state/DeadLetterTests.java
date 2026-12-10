package it.lap.roomflow.simulator.state;

import it.lap.roomflow.simulator.TestcontainersConfiguration;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Dead letters among the records the simulator replays at startup: they count as read, so the catch-up
 * still finishes. How often a record is tried before it is dead-lettered is asserted in
 * {@link StateEventListenerTests}. Own broker, so the invalid records do not end up in the other tests' topics.
 */
@Testcontainers
class DeadLetterTests {

    private static final String ROOM_ID = "00000000-0000-4000-a000-000000000101";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Container
    static final KafkaContainer kafka = new KafkaContainer(TestcontainersConfiguration.KAFKA_IMAGE);

    @Test
    void deadLettersInvalidEventsAndStillCatchesUp() throws Exception {
        String missingCapacity = """
                {"eventId":"3f6c1e2a-8b1d-4c39-9a51-0c2f7d1e5a09","eventType":"ROOM_CREATED",
                 "timestamp":"2026-12-09T08:00:00Z","room":{"id":"%s"}}""".formatted(ROOM_ID);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class))) {
            producer.send(new ProducerRecord<>("catalog.rooms", ROOM_ID,
                    SimulationStateTests.contract("room-created.json"))).get();
            producer.send(new ProducerRecord<>("catalog.rooms", ROOM_ID, missingCapacity)).get();
            // An invalid record is the last one on the topic at startup.
            producer.send(new ProducerRecord<>("catalog.rooms", ROOM_ID, "{not json")).get();
        }

        // Short retry pauses: the event without capacity is tried 3 times before it is dead-lettered.
        try (ConfigurableApplicationContext simulator = StateRebuildTests.startSimulator(kafka,
                "--simulator.kafka.retry-backoff=PT0.1S");
             KafkaConsumer<String, String> dlt = dltConsumer()) {
            await().atMost(TIMEOUT).until(() -> simulator.getBean(StartupCatchUp.class).isCaughtUp());
            assertThat(simulator.getBean(SimulationState.class).activeRooms()).hasSize(1);

            List<String> deadLetters = new ArrayList<>();
            await().atMost(TIMEOUT).untilAsserted(() -> {
                dlt.poll(Duration.ofMillis(500)).forEach(record -> deadLetters.add(record.value()));
                assertThat(deadLetters).containsExactlyInAnyOrder(missingCapacity, "{not json");
            });
        }
    }

    private static KafkaConsumer<String, String> dltConsumer() {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-dlt-reader",
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                // The DLT topic is auto-created by the first dead letter; refresh metadata quickly to see it.
                ConsumerConfig.METADATA_MAX_AGE_CONFIG, 500,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        consumer.subscribe(List.of("catalog.rooms.DLT"));
        return consumer;
    }
}
