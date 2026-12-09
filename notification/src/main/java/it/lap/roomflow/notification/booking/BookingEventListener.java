package it.lap.roomflow.notification.booking;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class BookingEventListener {

    private final JsonMapper jsonMapper;
    private final BookingNotificationService service;

    BookingEventListener(JsonMapper jsonMapper, BookingNotificationService service) {
        this.jsonMapper = jsonMapper;
        this.service = service;
    }

    @KafkaListener(topics = "bookings.events")
    void onMessage(ConsumerRecord<String, String> record) {
        BookingEvent event = jsonMapper.readValue(record.value(), BookingEvent.class);
        service.handle(event);
    }
}
