package it.lap.roomflow.booking.smoketest;

import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Keeps booking's room replica up to date and announces new bookings.
 */
@Component
class RoomReplicaConsumer {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final KafkaTemplate<String, String> kafka;
    private final RestClient catalog = RestClient.create("http://catalog-service:8080");

    RoomReplicaConsumer(JdbcTemplate jdbc, ObjectMapper mapper, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.kafka = kafka;
    }

    @KafkaListener(topics = "catalog.rooms")
    @Transactional
    void onRoomEvent(String value) {
        JsonNode event = mapper.readTree(value);
        JsonNode room = event.get("room");
        jdbc.update("INSERT INTO room_replica (id, name, capacity) VALUES (?, ?, ?)",
                UUID.fromString(room.get("id").asText()), room.get("name").asText(), room.get("capacity").asInt());
    }

    int capacityOf(UUID roomId) {
        return catalog.get().uri("/rooms/{id}", roomId).retrieve().body(JsonNode.class).get("capacity").asInt();
    }

    void publishCreated(UUID bookingId, UUID roomId, String start, String end) {
        String payload = mapper.writeValueAsString(Map.of(
                "eventId", UUID.randomUUID().toString(),
                "eventType", "BOOKING_CREATED",
                "booking", Map.of(
                        "id", bookingId.toString(),
                        "roomId", roomId.toString(),
                        "startTime", start,
                        "endTime", end)));
        kafka.send("bookings", bookingId.toString(), payload);
    }
}
