package it.lap.roomflow.simulator.reading;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Simulator settings from application.yaml, i.e. from {@code SIMULATOR_INTERVAL} and
 * {@code NO_SHOW_PROBABILITY} (docs/services/simulator.md#configuration).
 *
 * @param interval           time between two ticks; every active room gets one reading per tick
 * @param noShowProbability  share of bookings without a demo override that nobody attends, 0 to 1
 */
@ConfigurationProperties("simulator")
public record SimulatorProperties(Duration interval, double noShowProbability) {
}
