package it.lap.roomflow.simulator.reading;

import it.lap.roomflow.simulator.state.Room;
import it.lap.roomflow.simulator.state.SimulationState;
import it.lap.roomflow.simulator.state.StartupCatchUp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

/** Publishes one reading per active room every {@code SIMULATOR_INTERVAL}, once the state has caught up. */
@Component
class ReadingPublisher {

    static final String TOPIC = "sensors.occupancy";

    private static final Logger log = LoggerFactory.getLogger(ReadingPublisher.class);

    private final SimulationState state;
    private final StartupCatchUp catchUp;
    private final ReadingRules rules;
    private final HistoryBackfill history;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final RandomGenerator random = new SplittableRandom();
    private boolean started;

    ReadingPublisher(SimulationState state, StartupCatchUp catchUp, ReadingRules rules, HistoryBackfill history,
                     KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper, Clock clock) {
        this.state = state;
        this.catchUp = catchUp;
        this.rules = rules;
        this.history = history;
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    // fixedDelay, not fixedRate: after a stall (e.g. broker unreachable) missed ticks are not made up in a burst.
    @Scheduled(fixedDelayString = "${simulator.interval}")
    void tick() {
        if (!catchUp.isCaughtUp()) {
            log.debug("Not caught up with rooms and bookings yet, skipping tick");
            return;
        }
        Instant now = clock.instant();
        // Past readings of the demo history. Consumers keep each room's newest reading by its timestamp (booking:
        // GREATEST, analytics: measured_at), so these never replace a live one.
        for (SensorReading reading : history.due(state.bookings(), state::room, state::isSeededHistory, now)) {
            publish(reading);
        }
        List<Room> rooms = state.activeRooms();
        for (Room room : rooms) {
            try {
                int peopleCount = rules.peopleCount(room, state.bookingsOf(room.id()), now, random);
                publish(SensorReading.of(room.id(), peopleCount, now));
            } catch (RuntimeException e) {
                // One failing room must not cost the other rooms their reading in this tick.
                log.warn("Could not publish reading for roomId={}: {}", room.id(), e.getMessage());
            }
        }
        if (!started) {
            started = true;
            log.info("Started publishing readings for {} rooms", rooms.size());
        }
        log.debug("Published {} readings", rooms.size());
    }

    private void publish(SensorReading reading) {
        String key = reading.roomId().toString();
        kafkaTemplate.send(TOPIC, key, jsonMapper.writeValueAsString(reading))
                .whenComplete((result, exception) -> {
                    if (exception != null) {
                        log.warn("Could not publish reading eventId={} roomId={}: {}",
                                reading.eventId(), reading.roomId(), exception.getMessage());
                    }
                });
    }
}
