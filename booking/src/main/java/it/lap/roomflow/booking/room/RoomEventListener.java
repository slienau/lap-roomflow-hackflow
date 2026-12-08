package it.lap.roomflow.booking.room;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code catalog.rooms} in the service's fixed consumer group. Parsing only; the service owns the
 * transaction and the dedup. Failures are retried and dead-lettered by {@code KafkaErrorHandlingConfig}.
 */
@Component
class RoomEventListener {

    static final String TOPIC = "catalog.rooms";

    private final RoomReplicaService service;
    private final JsonMapper jsonMapper;

    RoomEventListener(RoomReplicaService service, JsonMapper jsonMapper) {
        this.service = service;
        this.jsonMapper = jsonMapper;
    }

    @KafkaListener(topics = TOPIC)
    void onRoomEvent(String value) {
        service.apply(jsonMapper.readValue(value, RoomEvent.class));
    }
}
