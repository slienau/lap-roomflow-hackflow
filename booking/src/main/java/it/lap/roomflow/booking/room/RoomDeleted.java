package it.lap.roomflow.booking.room;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by {@link RoomReplicaService} inside the consumer's transaction once a {@code ROOM_DELETED} was applied
 * to the replica (not for a duplicate or a stale event). Listeners run synchronously in that transaction, so their
 * changes commit or roll back with the replica change and the dedup mark. A Spring event instead of a direct call
 * keeps {@code room} free of dependencies on {@code booking}, which already depends on {@code room}.
 *
 * @param roomId    the deleted room
 * @param deletedAt the {@code timestamp} of the {@code ROOM_DELETED} event
 */
public record RoomDeleted(UUID roomId, Instant deletedAt) {
}
