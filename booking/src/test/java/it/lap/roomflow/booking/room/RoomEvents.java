package it.lap.roomflow.booking.room;

import tools.jackson.databind.json.JsonMapper;

/**
 * Lets tests outside this package apply a {@code catalog.rooms} event directly, without Kafka, exactly as the
 * listener would. Not a {@code @Component}, so component scanning skips it; a test registers it with
 * {@code @Import(RoomEvents.class)}.
 */
public class RoomEvents {

    private final RoomReplicaService service;
    private final JsonMapper jsonMapper;

    RoomEvents(RoomReplicaService service, JsonMapper jsonMapper) {
        this.service = service;
        this.jsonMapper = jsonMapper;
    }

    /** Parses {@code json} like the listener and applies it in the consumer's transaction. */
    public void apply(String json) {
        service.apply(jsonMapper.readValue(json, RoomEvent.class));
    }
}
