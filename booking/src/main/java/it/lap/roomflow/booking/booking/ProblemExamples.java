package it.lap.roomflow.booking.booking;

/**
 * Example error bodies for the OpenAPI docs (docs/api.md#error-body). Each one is a body the service's
 * {@code ApiExceptionHandler} returns; {@code code} and {@code errors} are top-level members, next to {@code detail}.
 */
final class ProblemExamples {

    static final String INVALID_QUERY = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Failed to convert 'from' with value: 'yesterday'",
              "instance": "/bookings"
            }""";

    static final String INVALID_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Failed to convert 'id' with value: 'not-a-uuid'",
              "instance": "/bookings/not-a-uuid"
            }""";

    static final String NOT_FOUND = """
            {
              "title": "Not Found",
              "status": 404,
              "detail": "Booking 7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d does not exist",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d"
            }""";

    static final String VALIDATION = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/bookings",
              "errors": [
                { "field": "end", "message": "must be after start" },
                { "field": "organizer", "message": "must be a well-formed email address" }
              ]
            }""";

    static final String UNREADABLE_VALUE = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/bookings",
              "errors": [
                { "field": "start", "message": "has an invalid value" }
              ]
            }""";

    static final String UNKNOWN_ROOM = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Room 7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a does not exist or has been deleted",
              "instance": "/bookings",
              "errors": [
                { "field": "roomId", "message": "must be an existing room" }
              ],
              "code": "UNKNOWN_ROOM"
            }""";

    static final String CAPACITY_EXCEEDED = """
            {
              "title": "Conflict",
              "status": 409,
              "detail": "Room A-101 Lecture Hall has a capacity of 120, but 150 attendees are expected",
              "instance": "/bookings",
              "code": "CAPACITY_EXCEEDED"
            }""";

    static final String BOOKING_OVERLAP = """
            {
              "title": "Conflict",
              "status": 409,
              "detail": "Room A-101 Lecture Hall is already booked from 2026-12-09T10:00:00Z to 2026-12-09T11:30:00Z \
            (booking e43915ac-ed44-484b-ab41-6608dea360d2)",
              "instance": "/bookings",
              "code": "BOOKING_OVERLAP"
            }""";

    static final String UPDATE_VALIDATION = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
              "errors": [
                { "field": "end", "message": "must be after start" },
                { "field": "roomId", "message": "must not change; to move a booking, cancel it and create a new one" }
              ]
            }""";

    static final String UPDATE_UNKNOWN_ROOM = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Room 00000000-0000-4000-a000-000000000101 does not exist or has been deleted",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
              "errors": [
                { "field": "roomId", "message": "must be an existing room" }
              ],
              "code": "UNKNOWN_ROOM"
            }""";

    static final String ILLEGAL_STATUS_TRANSITION = """
            {
              "title": "Conflict",
              "status": 409,
              "detail": "Booking 7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d is CANCELLED; only CONFIRMED bookings can be \
            changed or cancelled",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
              "code": "ILLEGAL_STATUS_TRANSITION"
            }""";

    static final String UPDATE_CAPACITY_EXCEEDED = """
            {
              "title": "Conflict",
              "status": 409,
              "detail": "Room A-101 Lecture Hall has a capacity of 120, but 150 attendees are expected",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
              "code": "CAPACITY_EXCEEDED"
            }""";

    static final String UPDATE_BOOKING_OVERLAP = """
            {
              "title": "Conflict",
              "status": 409,
              "detail": "Room A-101 Lecture Hall is already booked from 2026-12-09T10:00:00Z to 2026-12-09T11:30:00Z \
            (booking e43915ac-ed44-484b-ab41-6608dea360d2)",
              "instance": "/bookings/7a2b9c4d-1e3f-4a5b-8c6d-9e0f1a2b3c4d",
              "code": "BOOKING_OVERLAP"
            }""";

    private ProblemExamples() {
    }
}
