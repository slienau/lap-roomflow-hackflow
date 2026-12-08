package it.lap.roomflow.booking.room;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
class RoomReplicaListener {

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final RestClient catalog = RestClient.create("http://catalog-service:8080");

    RoomReplicaListener(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @KafkaListener(topics = "catalog.rooms")
    void onRoomEvent(String value) {
        JsonNode event = mapper.readTree(value);
        JsonNode room = event.get("room");
        UUID roomId = UUID.fromString(room.get("id").asText());
        String name = room.get("roomName").asText();
        int capacity = catalog.get().uri("/rooms/{id}", roomId).retrieve().body(JsonNode.class).get("capacity").asInt();
        jdbc.sql("insert into room_replica (id, name, capacity) values (?, ?, ?) "
                        + "on conflict (id) do update set name = excluded.name, capacity = excluded.capacity")
                .params(roomId, name, capacity)
                .update();
    }
}
