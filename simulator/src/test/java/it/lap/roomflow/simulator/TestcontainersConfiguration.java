package it.lap.roomflow.simulator;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real Kafka for integration tests, same image as docker-compose.yml.
 * {@link ServiceConnection} points Spring Kafka at this container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    /** Same tag as docker-compose.yml; also used by tests that start their own broker. */
    public static final String KAFKA_IMAGE = "apache/kafka:4.4.0";

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer(KAFKA_IMAGE);
    }
}
