package it.lap.roomflow.analytics.web;

/**
 * Example error bodies for the OpenAPI docs (docs/api.md#error-body). Each one is a body the service's
 * {@code ApiExceptionHandler} returns; {@code errors} is a top-level member, next to {@code detail}.
 */
public final class ProblemExamples {

    public static final String KPIS_INVALID_BUILDING_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Invalid parameter 'buildingId'",
              "instance": "/analytics/kpis",
              "errors": [
                { "field": "buildingId", "message": "must be a valid UUID" }
              ]
            }""";

    public static final String OCCUPANCY_INVALID_BUILDING_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Invalid parameter 'buildingId'",
              "instance": "/analytics/occupancy",
              "errors": [
                { "field": "buildingId", "message": "must be a valid UUID" }
              ]
            }""";

    public static final String BOOKINGS_PER_DAY_INVALID_BUILDING_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Invalid parameter 'buildingId'",
              "instance": "/analytics/bookings-per-day",
              "errors": [
                { "field": "buildingId", "message": "must be a valid UUID" }
              ]
            }""";

    public static final String BOOKED_VS_USED_INVALID_BUILDING_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Invalid parameter 'buildingId'",
              "instance": "/analytics/booked-vs-used",
              "errors": [
                { "field": "buildingId", "message": "must be a valid UUID" }
              ]
            }""";

    public static final String TOP_ROOMS_INVALID_BUILDING_ID = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Invalid parameter 'buildingId'",
              "instance": "/analytics/top-rooms",
              "errors": [
                { "field": "buildingId", "message": "must be a valid UUID" }
              ]
            }""";

    public static final String BOOKINGS_PER_DAY_OUT_OF_RANGE = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/analytics/bookings-per-day",
              "errors": [
                { "field": "days", "message": "must be greater than or equal to 1" }
              ]
            }""";

    public static final String BOOKED_VS_USED_OUT_OF_RANGE = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/analytics/booked-vs-used",
              "errors": [
                { "field": "days", "message": "must be less than or equal to 365" }
              ]
            }""";

    public static final String TOP_ROOMS_OUT_OF_RANGE = """
            {
              "title": "Bad Request",
              "status": 400,
              "detail": "Request validation failed",
              "instance": "/analytics/top-rooms",
              "errors": [
                { "field": "limit", "message": "must be less than or equal to 100" }
              ]
            }""";

    private ProblemExamples() {
    }
}
