package it.lap.roomflow.notification.booking;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Formats and sends booking notification e-mails through {@link JavaMailSender}.
 */
@Component
public class NotificationMailSender {

    private static final DateTimeFormatter TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ENGLISH);

    private final JavaMailSender mailSender;
    private final String mailFrom;
    private final ZoneId campusTimezone;

    public NotificationMailSender(
            JavaMailSender mailSender,
            @Value("${roomflow.notification.mail-from}") String mailFrom,
            @Value("${roomflow.notification.campus-timezone}") ZoneId campusTimezone) {
        this.mailSender = mailSender;
        this.mailFrom = mailFrom;
        this.campusTimezone = campusTimezone;
    }

    public void sendBookingConfirmed(BookingEvent.BookingPayload booking, String roomLabel) {
        String subject = "Booking confirmed: " + booking.title();
        String body = """
                Your booking is confirmed.

                Room: %s
                Title: %s
                Start: %s
                End: %s
                """.formatted(
                roomLabel,
                booking.title(),
                formatTime(booking.start()),
                formatTime(booking.end()));
        send(booking.organizer(), subject, body);
    }

    public void sendNoShowWarning(BookingEvent.BookingPayload booking, String roomLabel) {
        String subject = "No-show warning: " + booking.title();
        String body = """
                Your booking was marked as a no-show.
                The room was released because nobody showed up.

                Room: %s
                Title: %s
                Start: %s
                End: %s
                """.formatted(
                roomLabel,
                booking.title(),
                formatTime(booking.start()),
                formatTime(booking.end()));
        send(booking.organizer(), subject, body);
    }

    public void sendRoomDeletedCancellation(BookingEvent.BookingPayload booking, String roomLabel) {
        String subject = "Booking cancelled: " + booking.title();
        String body = """
                Your booking was cancelled because the room was removed.

                Room: %s
                Title: %s
                Start: %s
                End: %s
                """.formatted(
                roomLabel,
                booking.title(),
                formatTime(booking.start()),
                formatTime(booking.end()));
        send(booking.organizer(), subject, body);
    }

    private void send(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(mailFrom);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
    }

    private String formatTime(Instant instant) {
        return ZonedDateTime.ofInstant(instant, campusTimezone).format(TIME_FORMATTER);
    }
}
