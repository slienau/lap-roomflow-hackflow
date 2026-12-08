package it.lap.roomflow.booking.web;

import it.lap.roomflow.booking.booking.BookingNotFoundException;
import it.lap.roomflow.booking.booking.FieldViolation;
import it.lap.roomflow.booking.booking.IllegalStatusTransitionException;
import it.lap.roomflow.booking.booking.InvalidBookingException;
import it.lap.roomflow.booking.booking.UnknownRoomException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every expected failure into RFC 9457 Problem Details (docs/api.md#error-body). Spring's own exceptions
 * (malformed JSON, wrong parameter types, unknown paths) are handled by {@link ResponseEntityExceptionHandler};
 * validation failures add {@code errors}, business-rule rejections add {@code code}.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final String VALIDATION_FAILED = "Request validation failed";

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldViolation(error.getField(), error.getDefaultMessage()))
                .sorted(Comparator.comparing(FieldViolation::field))
                .toList();
        return handleExceptionInternal(ex, validationProblem(violations), headers, status, request);
    }

    /** Every problem names the request path as {@code instance} (docs/api.md#error-body). */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem
                && request instanceof ServletWebRequest servletRequest) {
            withInstance(problem, servletRequest.getRequest());
        }
        return response;
    }

    @ExceptionHandler
    ProblemDetail handleInvalidBooking(InvalidBookingException ex, HttpServletRequest request) {
        return withInstance(validationProblem(ex.getViolations()), request);
    }

    @ExceptionHandler
    ProblemDetail handleUnknownRoom(UnknownRoomException ex, HttpServletRequest request) {
        ProblemDetail problem = coded(HttpStatus.BAD_REQUEST, "UNKNOWN_ROOM", ex.getMessage());
        problem.setProperty("errors", List.of(new FieldViolation("roomId", "must be an existing room")));
        return withInstance(problem, request);
    }

    @ExceptionHandler
    ProblemDetail handleNotFound(BookingNotFoundException ex, HttpServletRequest request) {
        return withInstance(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage()), request);
    }

    @ExceptionHandler
    ProblemDetail handleIllegalStatusTransition(IllegalStatusTransitionException ex, HttpServletRequest request) {
        return withInstance(coded(HttpStatus.CONFLICT, "ILLEGAL_STATUS_TRANSITION", ex.getMessage()), request);
    }

    private static ProblemDetail withInstance(ProblemDetail problem, HttpServletRequest request) {
        if (problem.getInstance() == null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return problem;
    }

    private static ProblemDetail validationProblem(List<FieldViolation> violations) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, VALIDATION_FAILED);
        problem.setProperty("errors", violations);
        return problem;
    }

    private static ProblemDetail coded(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
