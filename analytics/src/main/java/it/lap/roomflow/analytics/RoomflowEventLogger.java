package it.lap.roomflow.analytics;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Walking-skeleton listener: logs every record so the wiring can be checked end to end.
 * Replaced by real consumers (idempotent, DLT) in the analytics work package.
 */
@Component
class RoomflowEventLogger {

    private static final Logger log = LoggerFactory.getLogger(RoomflowEventLogger.class);

    @KafkaListener(topics = {"catalog.rooms", "bookings.events", "sensors.occupancy"})
    void onEvent(ConsumerRecord<String, String> record) {
        log.info("Received topic={} partition={} offset={} key={} value={}",
                record.topic(), record.partition(), record.offset(), record.key(), record.value());
    }
}
