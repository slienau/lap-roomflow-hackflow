package it.lap.roomflow.booking;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on {@code @Scheduled} methods: the outbox relay (#19). Boot's scheduler has one thread by default, which the
 * relay blocks while the broker is down; the no-show sweep (#22) should add a second thread
 * (docs/services/booking.md#configuration).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {
}
