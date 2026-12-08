package it.lap.roomflow.simulator.reading;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Simulator settings from application.yaml (docs/services/simulator.md#configuration). The tick interval
 * ({@code SIMULATOR_INTERVAL}) is read directly by {@code @Scheduled} in {@link ReadingPublisher}.
 *
 * @param noShowProbability share of bookings without a demo override that nobody attends, 0 to 1
 *                          ({@code NO_SHOW_PROBABILITY})
 */
@ConfigurationProperties("simulator")
public record SimulatorProperties(double noShowProbability) {

    public SimulatorProperties {
        // A wrong .env (e.g. 20 meant as percent) stops the app at startup instead of silently skewing readings.
        if (noShowProbability < 0 || noShowProbability > 1) {
            throw new IllegalArgumentException(
                    "NO_SHOW_PROBABILITY must be between 0 and 1, was " + noShowProbability);
        }
    }
}
