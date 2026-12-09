package it.lap.roomflow.analytics.stream;

import java.time.Instant;

/**
 * Minimal JSON payload sent with an SSE change signal for human and log inspection.
 */
record ChangeSignalPayload(Instant at) {
}
