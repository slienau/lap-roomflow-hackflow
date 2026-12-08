package it.lap.roomflow.booking.kafka;

import java.time.Duration;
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
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Retries and dead letters for every listener of this service (docs/events.md#consumer-rules, rule 4):
 * 3 attempts, then the unchanged record goes to {@code <topic>.DLT}. Records that cannot become valid by
 * retrying (invalid JSON, contract violations) go there after the first attempt.
 *
 * <p>Spring Boot attaches a {@code CommonErrorHandler} bean to the default listener container factory.
 */
@Configuration(proxyBeanMethods = false)
class KafkaErrorHandlingConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaErrorHandlingConfig.class);

    /** 1 initial attempt + 2 retries = 3 attempts. */
    private static final long RETRIES = 2;

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<?, ?> kafkaTemplate, JsonMapper jsonMapper,
                                          @Value("${roomflow.kafka.retry-backoff}") Duration retryBackoff) {
        // Spring Kafka defaults to "<topic>-dlt"; our dead-letter topics are "<topic>.DLT" (docs/events.md#topics),
        // created by kafka-init with the source's partition count, so the partition number is kept.
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        DefaultErrorHandler handler = new DefaultErrorHandler((record, exception) -> {
            log.error("Dead-lettering eventId={} topic={} partition={} offset={}: {}",
                    eventId(jsonMapper, record.value()), record.topic(), record.partition(), record.offset(),
                    NestedExceptionUtils.getMostSpecificCause(exception).getMessage());
            deadLetters.accept(record, exception);
        }, new FixedBackOff(retryBackoff.toMillis(), RETRIES));
        handler.addNotRetryableExceptions(JacksonException.class, InvalidEventException.class);
        return handler;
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
