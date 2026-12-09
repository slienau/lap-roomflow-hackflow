package it.lap.roomflow.catalog.error;

/** Example error bodies for the OpenAPI docs (docs/api.md#error-body). */
public final class ProblemExamples {

    public static final String VALIDATION = """
            {
              "type": "about:blank",
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/buildings",
              "errors": [
                { "field": "name", "message": "must not be blank" }
              ]
            }""";

    public static final String INVALID_ID = """
            {
              "type": "about:blank",
              "title": "Bad Request",
              "status": 400,
              "detail": "Failed to convert 'id' with value: 'not-a-uuid'",
              "instance": "/buildings/not-a-uuid"
            }""";

    public static final String NOT_FOUND = """
            {
              "type": "about:blank",
              "title": "Not Found",
              "status": 404,
              "detail": "Building 7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a does not exist",
              "instance": "/buildings/7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a"
            }""";

    public static final String BUILDING_NOT_EMPTY = """
            {
              "type": "about:blank",
              "title": "Conflict",
              "status": 409,
              "detail": "Building Main Building (00000000-0000-4000-a000-0000000000b1) still has rooms; \
            delete them first",
              "instance": "/buildings/00000000-0000-4000-a000-0000000000b1",
              "code": "BUILDING_NOT_EMPTY"
            }""";

    public static final String INVALID_FILTER = """
            {
              "type": "about:blank",
              "title": "Bad Request",
              "status": 400,
              "detail": "Failed to convert 'type' with value: 'KITCHEN'",
              "instance": "/rooms"
            }""";

    public static final String ROOM_VALIDATION = """
            {
              "type": "about:blank",
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/rooms",
              "errors": [
                { "field": "capacity", "message": "must be less than or equal to 1000" },
                { "field": "buildingId", "message": "building 7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a does not exist" }
              ]
            }""";

    public static final String ROOM_NOT_FOUND = """
            {
              "type": "about:blank",
              "title": "Not Found",
              "status": 404,
              "detail": "Room 7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a does not exist",
              "instance": "/rooms/7a2b6c1e-1d0f-4b5e-9c3a-2f1e0d9c8b7a"
            }""";

    public static final String ROOM_NAME_TAKEN = """
            {
              "type": "about:blank",
              "title": "Conflict",
              "status": 409,
              "detail": "Building 00000000-0000-4000-a000-0000000000b1 already has a room named A-101 Lecture Hall",
              "instance": "/rooms"
            }""";

    private ProblemExamples() {
    }
}
