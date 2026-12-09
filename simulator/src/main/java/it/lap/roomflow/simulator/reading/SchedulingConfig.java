package it.lap.roomflow.simulator.reading;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(SimulatorProperties.class)
class SchedulingConfig {

    /** Injected instead of calling Instant.now(), so tests can fix the time (docs/guidelines.md). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
