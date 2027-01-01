package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** The uploaded file could not be handed to the processing service. */
public class EventPublishException extends ApplicationException {

    public EventPublishException(String message) {
        super(ErrorCode.EVENT_PUBLISH_FAILED, message);
    }

    public EventPublishException(String message, Throwable cause) {
        super(ErrorCode.EVENT_PUBLISH_FAILED, message, cause);
    }
}
