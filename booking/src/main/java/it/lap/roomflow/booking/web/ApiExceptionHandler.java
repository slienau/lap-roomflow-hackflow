package it.lap.roomflow.booking.web;

import it.lap.roomflow.booking.booking.BookingNotFoundException;
import it.lap.roomflow.booking.booking.BookingOverlapException;
import it.lap.roomflow.booking.booking.CapacityExceededException;
import it.lap.roomflow.booking.booking.FieldViolation;
import it.lap.roomflow.booking.booking.IllegalStatusTransitionException;
import it.lap.roomflow.booking.booking.InvalidBookingException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.InputCoercionException;
import tools.jackson.databind.DatabindException;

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
                .toList();
        return handleExceptionInternal(ex, validationProblem(VALIDATION_FAILED, violations), headers, status,
                request);
    }

    /**
     * A body field whose value cannot be bound (an unknown {@code status}, a malformed UUID or time, a fractional or
     * too large number) is reported as a field error; a body that is not valid JSON stays a plain 400.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        JacksonException bindingError = bindingErrorIn(ex);
        if (bindingError != null) {
            String field = bindingError.getPath().stream()
                    .map(reference -> reference.getPropertyName() != null
                            ? reference.getPropertyName()
                            : "[" + reference.getIndex() + "]")
                    .collect(Collectors.joining("."));
            if (!field.isEmpty()) {
                ProblemDetail problem = validationProblem(VALIDATION_FAILED,
                        List.of(new FieldViolation(field, "has an invalid value")));
                return handleExceptionInternal(ex, problem, headers, status, request);
            }
        }
        return super.handleHttpMessageNotReadable(ex, headers, status, request);
    }

    /**
     * The binding error in the cause chain. Not simply the innermost cause: for a time that does not parse, Jackson
     * chains the {@code DateTimeParseException} below its own exception. Besides binding errors, only a number too
     * large for its field ({@code InputCoercionException}) counts: other read errors such as a body cut off inside a
     * string also carry a path, but the body itself is broken, so they stay a plain 400 (docs/api.md#error-body).
     */
    private static @Nullable JacksonException bindingErrorIn(Throwable ex) {
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof DatabindException || cause instanceof InputCoercionException) {
                return (JacksonException) cause;
            }
        }
        return null;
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
        ProblemDetail problem = validationProblem(ex.getMessage(), ex.getViolations());
        if (ex.isUnknownRoom()) {
            problem.setProperty("code", "UNKNOWN_ROOM");
        }
        return withInstance(problem, request);
    }

    @ExceptionHandler
    ProblemDetail handleNotFound(BookingNotFoundException ex, HttpServletRequest request) {
        return withInstance(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage()), request);
    }

    @ExceptionHandler
    ProblemDetail handleIllegalStatusTransition(IllegalStatusTransitionException ex, HttpServletRequest request) {
        ProblemDetail problem = problemWithCode(HttpStatus.CONFLICT, "ILLEGAL_STATUS_TRANSITION", ex.getMessage());
        return withInstance(problem, request);
    }

    @ExceptionHandler
    ProblemDetail handleCapacityExceeded(CapacityExceededException ex, HttpServletRequest request) {
        return withInstance(problemWithCode(HttpStatus.CONFLICT, "CAPACITY_EXCEEDED", ex.getMessage()), request);
    }

    @ExceptionHandler
    ProblemDetail handleBookingOverlap(BookingOverlapException ex, HttpServletRequest request) {
        return withInstance(problemWithCode(HttpStatus.CONFLICT, "BOOKING_OVERLAP", ex.getMessage()), request);
    }

    /** A 400 listing every invalid field, sorted by field so the order does not depend on the validator. */
    private static ProblemDetail validationProblem(String detail, List<FieldViolation> violations) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setProperty("errors", violations.stream()
                .sorted(Comparator.comparing(FieldViolation::field).thenComparing(FieldViolation::message))
                .toList());
        return problem;
    }

    private static ProblemDetail problemWithCode(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }

    private static ProblemDetail withInstance(ProblemDetail problem, HttpServletRequest request) {
        if (problem.getInstance() == null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        return problem;
    }
}
