package com.ordermanagement.order.api.error;

import com.ordermanagement.order.exception.IdempotencyKeyReusedException;
import com.ordermanagement.order.exception.InvalidOrderException;
import com.ordermanagement.order.exception.OrderPublishingException;
import com.ordermanagement.order.exception.PublishingSuspendedException;
import com.ordermanagement.order.exception.TooManyOrdersException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.NonNull;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Turns exceptions into RFC 7807 "problem detail" responses. Spring MVC's own exceptions
 * (malformed JSON, wrong content type...) are handled by the parent class.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(InvalidOrderException.class)
    public ProblemDetail handleInvalidOrder(InvalidOrderException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setTitle("Invalid order");
        return problem;
    }

    @ExceptionHandler(IdempotencyKeyReusedException.class)
    public ProblemDetail handleIdempotencyKeyReused(IdempotencyKeyReusedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setTitle("Idempotency-Key reused");
        return problem;
    }

    /** Not logged: during a burst the log lines would only add load. The HTTP metrics count the 429s. */
    @ExceptionHandler(TooManyOrdersException.class)
    public ResponseEntity<ProblemDetail> handleTooManyOrders(TooManyOrdersException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                "Too many orders are arriving right now. Please try again shortly.");
        problem.setTitle("Too many orders");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, ex.getRetryAfter().toSeconds())))
                .body(problem);
    }

    @ExceptionHandler(OrderPublishingException.class)
    public ProblemDetail handlePublishingFailure(OrderPublishingException ex) {
        log.error(ex.getMessage(), ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "The order could not be sent for processing. Please try again later.");
        problem.setTitle("Messaging unavailable");
        problem.setProperty("orderId", ex.getOrderId());
        return problem;
    }

    /** The circuit breaker refused the order without calling Kafka; no stack trace, it is an expected state. */
    @ExceptionHandler(PublishingSuspendedException.class)
    public ResponseEntity<ProblemDetail> handlePublishingSuspended(PublishingSuspendedException ex) {
        log.warn("Order {} refused: Kafka circuit breaker is open", ex.getOrderId());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Orders cannot be sent for processing right now. Please try again later.");
        problem.setTitle("Messaging unavailable");
        problem.setProperty("orderId", ex.getOrderId());
        long retryAfterSeconds = Math.max(1, ex.getRetryAfter().toSeconds());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds))
                .body(problem);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred.");
        problem.setTitle("Internal error");
        return problem;
    }

    /** Adds a field-by-field list of validation messages to the default 400 response. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(@NonNull MethodArgumentNotValidException ex,
                                                                  @NonNull HttpHeaders headers,
                                                                  @NonNull HttpStatusCode status,
                                                                  @NonNull WebRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.putIfAbsent(error.getField(), Objects.requireNonNullElse(error.getDefaultMessage(), "is invalid"));
        }

        ProblemDetail problem = ex.getBody();
        problem.setTitle("Invalid request");
        problem.setDetail("One or more fields are invalid.");
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, status, request);
    }
}
