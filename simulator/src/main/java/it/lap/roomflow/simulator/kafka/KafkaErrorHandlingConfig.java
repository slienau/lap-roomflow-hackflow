package it.lap.roomflow.simulator.kafka;

import it.lap.roomflow.simulator.state.InvalidEventException;
import it.lap.roomflow.simulator.state.StartupCatchUp;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

/**
 * Retries and dead letters as in docs/events.md#consumer-rules (rule 4): 3 attempts, then the
 * record goes to {@code <topic>.DLT}. Unparseable or incomplete events are not retried.
 */
@Configuration(proxyBeanMethods = false)
class KafkaErrorHandlingConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaErrorHandlingConfig.class);

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> kafkaTemplate, JsonMapper jsonMapper,
                                          StartupCatchUp catchUp,
                                          @Value("${simulator.kafka.retry-backoff}") Duration retryBackOff) {
        // Spring Kafka 4 defaults to "<topic>-dlt"; our topics are "<topic>.DLT" (docs/events.md#topics),
        // created by kafka-init with the same partition count, so the same partition number is kept.
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        DefaultErrorHandler handler = new DefaultErrorHandler((record, exception) -> {
            log.error("Dead-lettering eventId={} topic={} partition={} offset={}: {}",
                    eventId(jsonMapper, record.value()), record.topic(), record.partition(), record.offset(),
                    exception.getMessage());
            deadLetters.accept(record, exception);
            // A dead-lettered record counts as read, or an invalid last record would block the catch-up.
            catchUp.processed(new TopicPartition(record.topic(), record.partition()), record.offset());
        }, new FixedBackOff(retryBackOff.toMillis(), 2L)); // 1 attempt + 2 retries = 3 attempts
        handler.addNotRetryableExceptions(JacksonException.class, InvalidEventException.class);
        return handler;
    }

    /** Best effort: an unparseable record has no readable eventId. */
    private static String eventId(JsonMapper jsonMapper, Object value) {
        try {
            return jsonMapper.readTree(String.valueOf(value)).path("eventId").asString("unknown");
        } catch (JacksonException e) {
            return "unknown";
        }
    }
}
