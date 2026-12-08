package it.lap.roomflow.simulator.state;

import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StartupReplayTests {

    private static final TopicPartition ROOMS = new TopicPartition("catalog.rooms", 0);

    private final MockConsumer<String, String> consumer = new MockConsumer<>("earliest");
    private final StartupCatchUp catchUp = new StartupCatchUp(new SimulationState());
    private final StartupReplay replay = new StartupReplay(catchUp, new GenericApplicationContext());

    @Test
    void firstAssignmentAfterStartReplaysFromTheBeginning() {
        assign(2, 10, 7);

        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(consumer.position(ROOMS)).isEqualTo(2);
        assertThat(catchUp.isCaughtUp()).isFalse();
        catchUp.processed(ROOMS, 9);
        assertThat(catchUp.isCaughtUp()).isTrue();
    }

    @Test
    void laterRebalanceResumesWhereItWas() {
        assign(0, 10, 0);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));
        catchUp.processed(ROOMS, 9);

        // Revoked and assigned again while running: keep the position, no replay of old snapshots.
        consumer.seek(ROOMS, 10);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(consumer.position(ROOMS)).isEqualTo(10);
    }

    @Test
    void partitionRevokedBeforeCatchingUpIsReplayedAgain() {
        assign(0, 10, 8);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        // Revoked before this run committed anything: the group still holds the previous run's offset 8.
        replay.onPartitionsRevokedBeforeCommit(consumer, List.of(ROOMS));
        consumer.seek(ROOMS, 8);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(consumer.position(ROOMS)).isZero();
        assertThat(catchUp.isCaughtUp()).isFalse();
    }

    @Test
    void partitionLostBeforeCatchingUpIsReplayedAgain() {
        assign(0, 10, 8);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        replay.onPartitionsLost(consumer, List.of(ROOMS));
        consumer.seek(ROOMS, 8);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(consumer.position(ROOMS)).isZero();
    }

    @Test
    void partitionRevokedAfterCatchingUpResumesWhereItWas() {
        assign(0, 10, 0);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));
        catchUp.processed(ROOMS, 9);

        replay.onPartitionsRevokedBeforeCommit(consumer, List.of(ROOMS));
        consumer.seek(ROOMS, 10);
        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(consumer.position(ROOMS)).isEqualTo(10);
    }

    @Test
    void emptyPartitionIsCaughtUpImmediately() {
        assign(5, 5, 5);

        replay.onPartitionsAssigned(consumer, List.of(ROOMS));

        assertThat(catchUp.isCaughtUp()).isTrue();
    }

    private void assign(long beginning, long end, long committedPosition) {
        consumer.assign(List.of(ROOMS));
        consumer.updateBeginningOffsets(Map.of(ROOMS, beginning));
        consumer.updateEndOffsets(Map.of(ROOMS, end));
        consumer.seek(ROOMS, committedPosition);
    }
}
