package it.lap.roomflow.simulator;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Walking-skeleton listener: logs every record on the topics this service consumes.
 * Replaced by real consumers (docs/services/simulator.md).
 */
@Component
class RoomflowEventLogger {

    private static final Logger log = LoggerFactory.getLogger(RoomflowEventLogger.class);

    @KafkaListener(topics = {"catalog.rooms", "bookings.events"})
    void onEvent(ConsumerRecord<String, String> record) {
        log.info("Received topic={} partition={} offset={} key={} value={}",
                record.topic(), record.partition(), record.offset(), record.key(), record.value());
    }
}
