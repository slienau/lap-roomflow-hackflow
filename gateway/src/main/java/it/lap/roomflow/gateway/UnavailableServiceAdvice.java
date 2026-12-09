package it.lap.roomflow.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

/**
 * A service that is down, restarting or not answering is an expected failure, not a bug: the gateway answers
 * 503 Problem Details instead of 500 (docs/api.md#status-codes). Nginx answers 502 when the gateway itself is down.
 */
@RestControllerAdvice
class UnavailableServiceAdvice {

    private static final Logger log = LoggerFactory.getLogger(UnavailableServiceAdvice.class);

    @ExceptionHandler(ResourceAccessException.class)
    ProblemDetail serviceUnavailable(ResourceAccessException e, HttpServletRequest request) {
        log.warn("Service behind {} is unavailable: {}", request.getRequestURI(), e.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The service behind " + request.getRequestURI() + " is not reachable right now. Try again shortly.");
        problem.setInstance(URI.create(request.getRequestURI()));
        return problem;
    }
}
