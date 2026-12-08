package it.lap.roomflow.booking;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Walking-skeleton listener: logs every record booking consumes, proving the wiring.
 * Replaced by the real consumers (room replica, check-in) in later issues.
 */
@Component
class RoomflowEventLogger {

    private static final Logger log = LoggerFactory.getLogger(RoomflowEventLogger.class);

    @KafkaListener(topics = {"catalog.rooms", "sensors.occupancy"})
    void onEvent(ConsumerRecord<String, String> record) {
        log.info("Received topic={} partition={} offset={} key={} value={}",
                record.topic(), record.partition(), record.offset(), record.key(), record.value());
    }
}
