package it.lap.roomflow.booking.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.lap.roomflow.booking.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link Outbox} only writes inside the caller's transaction (ADR 0004). Same context configuration as
 * BookingApplicationTests, so the context is shared.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class OutboxTests {

    private static final String TOPIC = "outbox.test";

    private static final String EVENT_TYPE = "TEST_EVENT";

    @Autowired
    private Outbox outbox;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void refusesToAddOutsideATransaction() {
        UUID eventId = UUID.randomUUID();

        assertThatThrownBy(() -> outbox.add(eventId, EVENT_TYPE, TOPIC, "key", "{}"))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(rows(eventId)).isZero();
    }

    @Test
    void storesRecordWithTheCallersTransaction() {
        UUID eventId = UUID.randomUUID();

        transactions.executeWithoutResult(status -> outbox.add(eventId, EVENT_TYPE, TOPIC, "key", "{}"));

        assertThat(rows(eventId)).isOne();
    }

    @Test
    void rollsBackRecordWithTheCallersTransaction() {
        UUID eventId = UUID.randomUUID();

        transactions.executeWithoutResult(status -> {
            outbox.add(eventId, EVENT_TYPE, TOPIC, "key", "{}");
            status.setRollbackOnly();
        });

        assertThat(rows(eventId)).isZero();
    }

    private long rows(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM outbox WHERE event_id = ?").param(eventId).query(Long.class).single();
    }
}
