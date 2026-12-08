package it.lap.roomflow.simulator.state;

import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells whether the simulator has replayed both input topics up to the end offsets they had at
 * startup. Readings are only published after that, so the first tick already knows every room
 * and booking (docs/services/simulator.md#state).
 */
@Component
public class StartupCatchUp {

    private static final Logger log = LoggerFactory.getLogger(StartupCatchUp.class);

    /** Offset of the last record still to replay, per partition not yet caught up. */
    private final Map<TopicPartition, Long> pending = new ConcurrentHashMap<>();
    private final SimulationState state;
    private volatile boolean anyAssigned;
    private volatile boolean caughtUp;

    StartupCatchUp(SimulationState state) {
        this.state = state;
    }

    /**
     * Registers newly assigned partitions with their offset range at assignment time.
     * A partition whose range is empty has nothing to replay.
     */
    void expect(Map<TopicPartition, Long> beginningOffsets, Map<TopicPartition, Long> endOffsets) {
        endOffsets.forEach((partition, end) -> {
            long beginning = beginningOffsets.getOrDefault(partition, 0L);
            if (end > beginning) {
                pending.put(partition, end - 1);
            }
        });
        anyAssigned = true;
        checkCaughtUp();
    }

    /** Called for every record that was applied or dead-lettered. */
    public void processed(TopicPartition partition, long offset) {
        pending.computeIfPresent(partition, (p, last) -> offset >= last ? null : last);
        checkCaughtUp();
    }

    public boolean isCaughtUp() {
        return caughtUp;
    }

    private void checkCaughtUp() {
        if (!caughtUp && anyAssigned && pending.isEmpty()) {
            caughtUp = true;
            log.info("Caught up with catalog.rooms and bookings.events: {} active rooms",
                    state.activeRooms().size());
        }
    }
}
