package it.lap.roomflow.simulator.state;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Consumes rooms and bookings into {@link SimulationState}. On every partition assignment it seeks
 * to the beginning, so a restarted simulator rebuilds its state from the full topics (ADR 0006).
 */
@Component
class StateEventListener implements ConsumerSeekAware {

    static final String ROOMS_TOPIC = "catalog.rooms";
    static final String BOOKINGS_TOPIC = "bookings.events";

    private static final Logger log = LoggerFactory.getLogger(StateEventListener.class);

    private final SimulationState state;
    private final StartupCatchUp catchUp;
    private final JsonMapper jsonMapper;
    private final KafkaAdmin kafkaAdmin;

    StateEventListener(SimulationState state, StartupCatchUp catchUp, JsonMapper jsonMapper, KafkaAdmin kafkaAdmin) {
        this.state = state;
        this.catchUp = catchUp;
        this.jsonMapper = jsonMapper;
        this.kafkaAdmin = kafkaAdmin;
    }

    @KafkaListener(topics = {ROOMS_TOPIC, BOOKINGS_TOPIC})
    void onEvent(ConsumerRecord<String, String> record) {
        try {
            switch (record.topic()) {
                case ROOMS_TOPIC -> state.apply(jsonMapper.readValue(record.value(), RoomEvent.class));
                case BOOKINGS_TOPIC -> state.apply(jsonMapper.readValue(record.value(), BookingEvent.class));
                default -> log.warn("Ignoring record from unexpected topic {}", record.topic());
            }
        } finally {
            // Also for a record that fails and gets dead-lettered: otherwise an invalid last record
            // would keep the simulator from ever catching up and publishing readings.
            catchUp.processed(new TopicPartition(record.topic(), record.partition()), record.offset());
        }
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        Collection<TopicPartition> partitions = assignments.keySet();
        log.info("Partitions assigned {}: seeking to the beginning to rebuild state", partitions);
        callback.seekToBeginning(partitions);
        catchUp.expect(offsets(partitions, OffsetSpec.earliest()), offsets(partitions, OffsetSpec.latest()));
    }

    private Map<TopicPartition, Long> offsets(Collection<TopicPartition> partitions, OffsetSpec spec) {
        try (Admin admin = Admin.create(kafkaAdmin.getConfigurationProperties())) {
            Map<TopicPartition, OffsetSpec> request = partitions.stream()
                    .collect(Collectors.toMap(Function.identity(), p -> spec));
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> result =
                    admin.listOffsets(request).all().get();
            return result.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().offset()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading offsets of " + partitions, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Could not read offsets of " + partitions, e);
        }
    }
}
