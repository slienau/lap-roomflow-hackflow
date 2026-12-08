package it.lap.roomflow.analytics.booking;

import it.lap.roomflow.analytics.kafka.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BookingReadModelService {

    private static final Logger log = LoggerFactory.getLogger(BookingReadModelService.class);

    private final ProcessedEventRepository processedEvents;
    private final BookingRepository bookings;

    public BookingReadModelService(ProcessedEventRepository processedEvents, BookingRepository bookings) {
        this.processedEvents = processedEvents;
        this.bookings = bookings;
    }

    @Transactional
    public void handle(BookingEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            log.info("Skipping duplicate booking event eventId={}", event.eventId());
            return;
        }
        BookingEvent.BookingSnapshot booking = event.booking();
        bookings.upsert(booking.id(), booking.roomId(), booking.start(), booking.end(),
                booking.status(), booking.createdAt(), event.timestamp());
        log.info("Applied {} for bookingId={} roomId={} status={} eventId={}",
                event.eventType(), booking.id(), booking.roomId(), booking.status(), event.eventId());
    }
}
