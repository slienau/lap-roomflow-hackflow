package it.lap.roomflow.notification.room;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class RoomEventListener {

    private final JsonMapper jsonMapper;
    private final RoomReplicaService service;

    RoomEventListener(JsonMapper jsonMapper, RoomReplicaService service) {
        this.jsonMapper = jsonMapper;
        this.service = service;
    }

    @KafkaListener(topics = "catalog.rooms")
    void onMessage(ConsumerRecord<String, String> record) {
        RoomEvent event = jsonMapper.readValue(record.value(), RoomEvent.class);
        event.validate();
        service.handle(event);
    }
}
