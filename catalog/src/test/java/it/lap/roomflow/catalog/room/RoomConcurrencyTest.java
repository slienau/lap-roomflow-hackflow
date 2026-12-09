package it.lap.roomflow.catalog.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import it.lap.roomflow.catalog.TestcontainersConfiguration;
import it.lap.roomflow.catalog.building.BuildingRequest;
import it.lap.roomflow.catalog.building.BuildingService;
import it.lap.roomflow.catalog.error.NotFoundException;
import it.lap.roomflow.catalog.outbox.OutboxEvent;
import it.lap.roomflow.catalog.outbox.OutboxRepository;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two changes of the same room at the same time: the second waits for the first to commit, so the last event on
 * catalog.rooms always shows the room as the database has it (docs/events.md#producer-rules, per-room order).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RoomConcurrencyTest {

    @Autowired
    private RoomService service;

    @Autowired
    private BuildingService buildings;

    @Autowired
    private OutboxRepository outbox;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcClient jdbc;

    private UUID buildingId;
    private UUID roomId;

    @BeforeEach
    void createRoom() {
        buildingId = buildings.create(new BuildingRequest("Concurrency Building", "Via Roma 9")).id();
        roomId = service.create(request(120)).id();
    }

    @Test
    void noOpUpdateWaitsForARunningUpdateAndPublishesAfterIt() throws Exception {
        CompletableFuture<?> secondUpdate = whileFirstChangeIsOpen(
                () -> service.update(roomId, request(100)),
                () -> service.update(roomId, request(120)));

        secondUpdate.get(10, TimeUnit.SECONDS);
        assertThat(service.findById(roomId).capacity()).isEqualTo(120);
        assertThat(capacities()).containsExactly(120, 100, 120);
    }

    @Test
    void updateWaitingForADeleteFindsNothingAndPublishesNothing() throws Exception {
        CompletableFuture<?> update = whileFirstChangeIsOpen(
                () -> service.delete(roomId),
                () -> service.update(roomId, request(120)));

        assertThat(update).failsWithin(10, TimeUnit.SECONDS).withThrowableThat()
                .havingRootCause().isInstanceOf(NotFoundException.class);
        assertThat(eventTypes()).containsExactly("ROOM_CREATED", "ROOM_DELETED");
    }

    /**
     * Runs {@code first} in a transaction that stays open, starts {@code second} in another thread, waits until
     * PostgreSQL shows it blocked on the row lock, then commits {@code first}.
     */
    private CompletableFuture<?> whileFirstChangeIsOpen(Runnable first, Runnable second) throws Exception {
        CountDownLatch firstDone = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        CompletableFuture<?> firstTx = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
            first.run();
            firstDone.countDown();
            awaitLatch(commit);
        }));
        awaitLatch(firstDone);

        CompletableFuture<?> secondTx = CompletableFuture.runAsync(second);
        // PostgreSQL reports the second transaction as waiting for a lock: proof that it blocks, without a sleep.
        await().atMost(Duration.ofSeconds(10)).until(this::transactionsWaitingForALock, waiting -> waiting > 0);
        assertThat(secondTx).as("second change waits for the row lock").isNotCompleted();

        commit.countDown();
        firstTx.get(10, TimeUnit.SECONDS);
        return secondTx;
    }

    private int transactionsWaitingForALock() {
        return jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")
                .query(Integer.class).single();
    }

    private List<OutboxEvent> events() {
        return outbox.findAll().stream()
                .filter(e -> e.getEventKey().equals(roomId.toString()))
                .sorted(Comparator.comparing(OutboxEvent::getId))
                .toList();
    }

    private List<Integer> capacities() {
        return events().stream().map(e -> JsonPath.<Integer>read(e.getPayload(), "$.room.capacity")).toList();
    }

    private List<String> eventTypes() {
        return events().stream().map(OutboxEvent::getEventType).toList();
    }

    private RoomRequest request(int capacity) {
        return new RoomRequest(buildingId, "C-101", capacity, RoomType.LECTURE, List.of());
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
