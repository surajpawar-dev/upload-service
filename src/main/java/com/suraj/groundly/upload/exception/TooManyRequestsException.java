package com.suraj.groundly.upload.exception;

import java.time.Duration;

/** A person started too many uploads or imports in a short time and has to wait a little. */
public class TooManyRequestsException extends UsageLimitException {

    private final transient Duration retryAfter;

    public TooManyRequestsException(ErrorCode code, String detail, Duration retryAfter) {
        super(code, detail);
        this.retryAfter = retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }
}
