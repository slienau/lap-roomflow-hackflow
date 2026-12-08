package it.lap.roomflow.booking.kafka;

import java.time.Duration;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Retries and dead letters for every listener of this service (docs/events.md#consumer-rules, rule 4):
 * 3 attempts, then the unchanged record goes to {@code <topic>.DLT}. Only JSON that cannot be parsed goes
 * there after the first attempt; every other failure, contract violations included, is retried.
 *
 * <p>Spring Boot attaches a {@code CommonErrorHandler} bean to the default listener container factory.
 */
@Configuration(proxyBeanMethods = false)
class KafkaErrorHandlingConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaErrorHandlingConfig.class);

    /** 1 initial attempt + 2 retries = 3 attempts. */
    private static final int RETRIES = 2;

    /** Pauses of 1x and 5x the initial pause: with PT2S, 2 s then 10 s, enough for a database restart. */
    private static final double BACKOFF_MULTIPLIER = 5.0;

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<?, ?> kafkaTemplate, JsonMapper jsonMapper,
                                          @Value("${roomflow.kafka.retry-backoff}") Duration retryBackoff) {
        // Spring Kafka defaults to "<topic>-dlt"; our dead-letter topics are "<topic>.DLT" (docs/events.md#topics),
        // created by kafka-init with the source's partition count, so the partition number is kept.
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        DefaultErrorHandler handler = new DefaultErrorHandler((record, exception) -> {
            try {
                deadLetters.accept(record, exception);
            } catch (RuntimeException publishFailure) {
                log.error("Dead-letter publish failed, record will be retried: {}", describe(jsonMapper, record),
                        publishFailure);
                throw publishFailure;
            }
            log.error("Dead-lettered {}: {}", describe(jsonMapper, record),
                    NestedExceptionUtils.getMostSpecificCause(exception).getMessage());
        }, backOff(retryBackoff));
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }

    private static ExponentialBackOffWithMaxRetries backOff(Duration initialPause) {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(RETRIES);
        backOff.setInitialInterval(initialPause.toMillis());
        backOff.setMultiplier(BACKOFF_MULTIPLIER);
        return backOff;
    }

    private static String describe(JsonMapper jsonMapper, ConsumerRecord<?, ?> record) {
        return "eventId=%s topic=%s partition=%d offset=%d".formatted(
                eventId(jsonMapper, record.value()), record.topic(), record.partition(), record.offset());
    }

    /** Best effort for the log line: an unparseable record has no readable eventId. */
    private static String eventId(JsonMapper jsonMapper, Object value) {
        try {
            return jsonMapper.readTree(String.valueOf(value)).path("eventId").asString("unknown");
        } catch (JacksonException e) {
            return "unknown";
        }
    }
}
