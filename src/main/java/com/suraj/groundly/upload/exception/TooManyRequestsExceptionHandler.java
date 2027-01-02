package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ProblemDetails;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Answers 429 with a Retry-After header, so clients know how long to wait. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TooManyRequestsExceptionHandler {

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ProblemDetail> handle(
            TooManyRequestsException exception, HttpServletRequest request) {
        ProblemDetail problem =
                ProblemDetails.of(
                        exception.errorCode(), exception.getMessage(), request.getRequestURI());
        long seconds = Math.max(1, (exception.getRetryAfter().toMillis() + 999) / 1000);
        return ResponseEntity.status(problem.getStatus())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(seconds))
                .body(problem);
    }
}
