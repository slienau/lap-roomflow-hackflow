package it.lap.roomflow.booking;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on {@code @Scheduled} methods: the outbox relay (#19) and the no-show sweep (#22). The relay blocks its thread
 * while the broker is down, so the scheduler has two threads ({@code spring.task.scheduling.pool.size}) and the sweep
 * never waits behind it (docs/services/booking.md#configuration).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {
}
