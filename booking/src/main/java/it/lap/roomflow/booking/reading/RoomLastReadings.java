package it.lap.roomflow.booking.reading;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@code room_last_reading}: the latest processed reading per room (docs/services/booking.md#data-model). */
@Repository
public class RoomLastReadings {

    private final JdbcClient jdbc;

    RoomLastReadings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records a processed reading. The stored time only moves forward ({@code GREATEST}): readings of one room
     * arrive in order, but historical readings (docs/services/simulator.md, demo history) arrive after live ones.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void record(UUID roomId, Instant readingAt) {
        jdbc.sql("""
                INSERT INTO room_last_reading (room_id, reading_at) VALUES (:roomId, :readingAt)
                ON CONFLICT (room_id) DO UPDATE
                   SET reading_at = GREATEST(room_last_reading.reading_at, EXCLUDED.reading_at)
                """)
                .param("roomId", roomId)
                .param("readingAt", Timestamp.from(readingAt))
                .update();
    }

    /** The latest processed reading of the room, if any. */
    public Optional<Instant> latest(UUID roomId) {
        return jdbc.sql("SELECT reading_at FROM room_last_reading WHERE room_id = :roomId")
                .param("roomId", roomId)
                .query(Timestamp.class)
                .optional()
                .map(Timestamp::toInstant);
    }
}
