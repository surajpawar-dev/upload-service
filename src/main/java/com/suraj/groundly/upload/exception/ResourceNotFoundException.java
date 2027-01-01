package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** The file was not found. */
public class ResourceNotFoundException extends ApplicationException {

    public ResourceNotFoundException(String message) {
        super(ErrorCode.FILE_NOT_FOUND, message);
    }
}
