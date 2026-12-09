package it.lap.roomflow.booking.reading;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code sensors.occupancy} in the service's fixed consumer group. Parsing only; the service owns the
 * transaction and the dedup. Failures are retried and dead-lettered by {@code KafkaErrorHandlingConfig}.
 */
@Component
class SensorReadingListener {

    static final String TOPIC = "sensors.occupancy";

    private final SensorReadingService service;
    private final JsonMapper jsonMapper;

    SensorReadingListener(SensorReadingService service, JsonMapper jsonMapper) {
        this.service = service;
        this.jsonMapper = jsonMapper;
    }

    @KafkaListener(topics = TOPIC)
    void onReading(String value) {
        service.apply(jsonMapper.readValue(value, SensorReading.class));
    }
}
