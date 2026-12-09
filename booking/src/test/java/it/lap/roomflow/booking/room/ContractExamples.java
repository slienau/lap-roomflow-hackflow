package it.lap.roomflow.booking.room;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** The shared event examples in contracts/events (ADR 0003), read from the repo so tests follow contract changes. */
public final class ContractExamples {

    static final UUID ROOM_ID = UUID.fromString("00000000-0000-4000-a000-000000000101");

    private ContractExamples() {
    }

    public static String read(String file) {
        try {
            return Files.readString(Path.of("../contracts/events", file));
        } catch (IOException e) {
            throw new IllegalStateException("Contract example " + file + " not found", e);
        }
    }

    /** The example with a fresh eventId and room id, for tests that must not collide with other tests' events. */
    public static String readWithFreshIds(String file, UUID roomId) {
        return read(file)
                .replaceFirst("\"eventId\": \"[^\"]+\"", "\"eventId\": \"" + UUID.randomUUID() + "\"")
                .replace(ROOM_ID.toString(), roomId.toString());
    }
}
