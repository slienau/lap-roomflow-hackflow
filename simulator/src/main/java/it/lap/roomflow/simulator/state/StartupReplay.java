package it.lap.roomflow.simulator.state;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rebuilds the state on every start (ADR 0006): the first time after start that a partition is
 * assigned, it seeks to the beginning and registers the partition's offset range with
 * {@link StartupCatchUp}. A later rebalance resumes from the committed offsets instead, so a running
 * simulator never falls back to old snapshots. A partition revoked or lost before the simulator has
 * caught up is replayed from the beginning again when it comes back: this run may not have committed
 * anything for it yet, and resuming from the previous run's committed offset would skip records.
 * Spring Boot registers this bean on the listener container.
 */
@Component
class StartupReplay implements ConsumerAwareRebalanceListener {

    private static final Logger log = LoggerFactory.getLogger(StartupReplay.class);

    /** Partitions replayed since start; only touched by the single consumer thread. */
    private final Set<TopicPartition> replayed = new HashSet<>();
    private final StartupCatchUp catchUp;
    private final ApplicationContext context;

    StartupReplay(StartupCatchUp catchUp, ApplicationContext context) {
        this.catchUp = catchUp;
        this.context = context;
    }

    @Override
    public void onPartitionsRevokedBeforeCommit(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        forgetUntilCaughtUp(partitions);
    }

    @Override
    public void onPartitionsLost(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        forgetUntilCaughtUp(partitions);
    }

    /** Re-applying snapshots is idempotent, and nothing is published before catching up. */
    private void forgetUntilCaughtUp(Collection<TopicPartition> partitions) {
        if (!catchUp.isCaughtUp()) {
            replayed.removeAll(partitions);
        }
    }

    @Override
    public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        List<TopicPartition> fresh = partitions.stream().filter(p -> !replayed.contains(p)).toList();
        if (fresh.isEmpty()) {
            return;
        }
        try {
            // Offsets first: if reading them fails, nothing has changed yet.
            Map<TopicPartition, Long> beginning = consumer.beginningOffsets(fresh);
            Map<TopicPartition, Long> end = consumer.endOffsets(fresh);
            consumer.seekToBeginning(fresh);
            catchUp.expect(beginning, end);
            replayed.addAll(fresh);
            log.info("Replaying {} from the beginning to rebuild state", fresh);
        } catch (KafkaException e) {
            // Without the offsets the simulator would never know it has caught up and would never
            // publish. Exit instead, so compose (restart: unless-stopped) starts it again. A separate
            // thread, because closing the context waits for this consumer thread to finish.
            log.error("Could not read offsets of {}, exiting: {}", fresh, e.getMessage());
            new Thread(() -> System.exit(SpringApplication.exit(context, () -> 1)), "simulator-exit").start();
        }
    }
}
