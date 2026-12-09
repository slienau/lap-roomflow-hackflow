package it.lap.roomflow.analytics.stream;

/**
 * Read-model data domains whose updates are signalled to dashboard SSE clients.
 */
public enum ChangeKind {
    ROOMS("rooms-changed"),
    BOOKINGS("bookings-changed"),
    OCCUPANCY("occupancy-changed");

    private final String eventName;

    ChangeKind(String eventName) {
        this.eventName = eventName;
    }

    public String eventName() {
        return eventName;
    }
}
