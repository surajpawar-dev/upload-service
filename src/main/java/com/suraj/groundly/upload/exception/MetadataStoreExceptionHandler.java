package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ProblemDetails;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Returns 503 when the metadata index cannot be reached, so clients know to retry. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MetadataStoreExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(MetadataStoreExceptionHandler.class);
    private static final String UNAVAILABLE = "File metadata cannot be read or saved right now";

    @ExceptionHandler(DataAccessResourceFailureException.class)
    ProblemDetail handleUnavailable(
            DataAccessResourceFailureException ex, HttpServletRequest request) {
        log.warn("Metadata store unavailable path={}", request.getRequestURI(), ex);
        return ProblemDetails.of(
                ErrorCode.METADATA_STORE_UNAVAILABLE, UNAVAILABLE, request.getRequestURI());
    }
}
