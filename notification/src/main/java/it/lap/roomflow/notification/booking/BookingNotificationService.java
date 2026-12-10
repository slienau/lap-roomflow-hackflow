package it.lap.roomflow.notification.booking;

import it.lap.roomflow.notification.kafka.ProcessedEventRepository;
import it.lap.roomflow.notification.room.RoomRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processes {@code bookings.events} idempotently and sends e-mail notifications inside one transaction
 * (docs/services/notification.md#rules).
 */
@Service
public class BookingNotificationService {

    private static final Logger log = LoggerFactory.getLogger(BookingNotificationService.class);

    /**
     * Title marker of the seeded demo history (docs/services/booking.md#demo-history): those bookings happened days
     * ago, so nobody is told about them now.
     */
    static final String DEMO_HISTORY_MARK = "[history]";

    private final ProcessedEventRepository processedEventRepository;
    private final RoomRepository roomRepository;
    private final NotificationMailSender mailSender;

    public BookingNotificationService(
            ProcessedEventRepository processedEventRepository,
            RoomRepository roomRepository,
            NotificationMailSender mailSender) {
        this.processedEventRepository = processedEventRepository;
        this.roomRepository = roomRepository;
        this.mailSender = mailSender;
    }

    @Transactional
    public void handle(BookingEvent event) {
        event.validate();
        if (!processedEventRepository.markProcessed(event.eventId())) {
            log.info("Skipping duplicate booking event eventId={}", event.eventId());
            return;
        }
        BookingEvent.BookingPayload booking = event.booking();
        if (booking.title() != null && booking.title().contains(DEMO_HISTORY_MARK)) {
            log.info("Ignored {} for demo-history bookingId={} eventId={}",
                    event.eventType(), booking.id(), event.eventId());
            return;
        }
        String roomLabel = roomRepository.findNameById(booking.roomId())
                .orElse(booking.roomId().toString());
        switch (event.eventType()) {
            case BOOKING_CREATED -> {
                mailSender.sendBookingConfirmed(booking, roomLabel);
                log.info("Sent confirmation e-mail for bookingId={} roomId={} eventId={}",
                        booking.id(), booking.roomId(), event.eventId());
            }
            case BOOKING_NO_SHOW -> {
                mailSender.sendNoShowWarning(booking, roomLabel);
                log.info("Sent no-show warning e-mail for bookingId={} roomId={} eventId={}",
                        booking.id(), booking.roomId(), event.eventId());
            }
            case BOOKING_CANCELLED -> {
                if (event.reason() == CancellationReason.ROOM_DELETED) {
                    mailSender.sendRoomDeletedCancellation(booking, roomLabel);
                    log.info("Sent room-deleted cancellation e-mail for bookingId={} roomId={} eventId={}",
                            booking.id(), booking.roomId(), event.eventId());
                } else {
                    log.info("Ignored {} for bookingId={} eventId={} reason={}",
                            event.eventType(), booking.id(), event.eventId(), event.reason());
                }
            }
            case BOOKING_UPDATED, BOOKING_CHECKED_IN ->
                log.info("Ignored {} for bookingId={} eventId={}",
                        event.eventType(), booking.id(), event.eventId());
        }
    }
}
