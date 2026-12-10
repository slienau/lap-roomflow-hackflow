package it.lap.roomflow.simulator.state;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

/**
 * Consumes rooms and bookings into {@link SimulationState}. Where it starts reading is decided by
 * {@link StartupReplay}, which seeks to the beginning once per partition after every start (ADR 0006).
 */
@Component
class StateEventListener {

    static final String ROOMS_TOPIC = "catalog.rooms";
    static final String BOOKINGS_TOPIC = "bookings.events";

    private static final Logger log = LoggerFactory.getLogger(StateEventListener.class);

    private final SimulationState state;
    private final StartupCatchUp catchUp;
    private final JsonMapper jsonMapper;

    StateEventListener(SimulationState state, StartupCatchUp catchUp, JsonMapper jsonMapper) {
        this.state = state;
        this.catchUp = catchUp;
        this.jsonMapper = jsonMapper;
    }

    @KafkaListener(topics = {ROOMS_TOPIC, BOOKINGS_TOPIC})
    void onEvent(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidEventException("Record at offset " + record.offset() + " has no value");
        }
        switch (record.topic()) {
            case ROOMS_TOPIC -> state.apply(jsonMapper.readValue(record.value(), RoomEvent.class));
            case BOOKINGS_TOPIC -> state.apply(jsonMapper.readValue(record.value(), BookingEvent.class),
                    Instant.ofEpochMilli(record.timestamp()));
            default -> log.warn("Ignoring record from unexpected topic {}", record.topic());
        }
        // Only after success; a dead-lettered record is counted by the recoverer (KafkaErrorHandlingConfig),
        // so a record that is still being retried does not count as read yet.
        catchUp.processed(new TopicPartition(record.topic(), record.partition()), record.offset());
    }
}
