package it.lap.roomflow.analytics.occupancy;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class SensorReadingListener {

    private final JsonMapper jsonMapper;
    private final OccupancyReadModelService service;

    SensorReadingListener(JsonMapper jsonMapper, OccupancyReadModelService service) {
        this.jsonMapper = jsonMapper;
        this.service = service;
    }

    @KafkaListener(topics = "sensors.occupancy")
    void onMessage(ConsumerRecord<String, String> record) {
        SensorReadingEvent event = jsonMapper.readValue(record.value(), SensorReadingEvent.class);
        event.validate();
        service.handle(event);
    }
}
