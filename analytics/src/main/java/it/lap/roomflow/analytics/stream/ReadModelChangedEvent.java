package it.lap.roomflow.analytics.stream;

/**
 * Internal Spring application event published inside a read-model transaction when data changes.
 */
public record ReadModelChangedEvent(ChangeKind kind) {
}
