package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** The request does not describe a valid document upload. */
public class InvalidUploadRequestException extends ApplicationException {

    public InvalidUploadRequestException(String message) {
        super(ErrorCode.INVALID_UPLOAD, message);
    }
}
