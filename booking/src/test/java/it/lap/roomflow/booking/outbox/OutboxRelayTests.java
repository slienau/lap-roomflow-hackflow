package it.lap.roomflow.booking.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The relay against real Kafka and PostgreSQL (ADR 0004). The poll interval is an hour, so the scheduled run never
 * fires and every test calls {@link OutboxRelay#publishPending()} itself. Every test uses its own key, so tests never
 * depend on each other's records.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "roomflow.outbox.poll-interval=PT1H")
class OutboxRelayTests {

    private static final String TOPIC = "outbox.relay.test";

    private static final String EVENT_TYPE = "TEST_EVENT";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private Outbox outbox;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    /** Raw type: Boot declares the bean as {@code KafkaTemplate<?, ?>}, which a typed spy field cannot match. */
    @SuppressWarnings("rawtypes")
    @MockitoSpyBean
    private KafkaTemplate kafkaTemplate;

    private Consumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> received = new ArrayList<>();

    @BeforeEach
    void subscribe() {
        Properties overrides = new Properties();
        // The test topic is auto-created by the first record; refresh metadata quickly to see it.
        overrides.put(ConsumerConfig.METADATA_MAX_AGE_CONFIG, "500");
        consumer = consumerFactory.createConsumer("test-relay-reader-" + UUID.randomUUID(), null, null, overrides);
        consumer.subscribe(List.of(TOPIC));
    }

    @AfterEach
    void closeConsumer() {
        consumer.close();
    }

    @Test
    void publishesInInsertionOrderAndMarksRowsSent() {
        String key = UUID.randomUUID().toString();
        List<UUID> eventIds = add(key, "first", "second", "third");

        relay.publishPending();

        awaitValues(key, "first", "second", "third");
        assertThat(eventIds).allSatisfy(eventId -> assertThat(sentAt(eventId)).isNotNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsAtFirstFailureAndRetriesInOrderOnNextRun() {
        String key = UUID.randomUUID().toString();
        List<UUID> eventIds = add(key, "first", "second", "third");
        Mockito.doReturn(CompletableFuture.failedFuture(new KafkaException("broker unavailable")))
                .doCallRealMethod()
                .when(kafkaTemplate).send(TOPIC, key, "second");

        relay.publishPending();

        awaitValues(key, "first");
        assertThat(sentAt(eventIds.get(0))).isNotNull();
        assertThat(sentAt(eventIds.get(1))).isNull();
        assertThat(sentAt(eventIds.get(2))).isNull();
        verify(kafkaTemplate, never()).send(TOPIC, key, "third");

        relay.publishPending();

        awaitValues(key, "first", "second", "third");
        assertThat(eventIds).allSatisfy(eventId -> assertThat(sentAt(eventId)).isNotNull());
    }

    private List<UUID> add(String key, String... payloads) {
        List<UUID> eventIds = new ArrayList<>();
        for (String payload : payloads) {
            UUID eventId = UUID.randomUUID();
            // One transaction per row, like one booking change per request.
            transactions.executeWithoutResult(status -> outbox.add(eventId, EVENT_TYPE, TOPIC, key, payload));
            eventIds.add(eventId);
        }
        return eventIds;
    }

    private void awaitValues(String key, String... expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            assertThat(received.stream().filter(record -> key.equals(record.key())).map(ConsumerRecord::value))
                    .containsExactly(expected);
        });
    }

    private Instant sentAt(UUID eventId) {
        return jdbc.sql("SELECT sent_at FROM outbox WHERE event_id = ?").param(eventId)
                .query((rs, row) -> rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant())
                .list().getFirst();
    }
}
