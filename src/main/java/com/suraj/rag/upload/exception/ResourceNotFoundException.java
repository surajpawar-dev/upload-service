package com.suraj.rag.upload.exception;

import com.suraj.rag.upload.platform.error.ApplicationException;

/** The file was not found. */
public class ResourceNotFoundException extends ApplicationException {

    public ResourceNotFoundException(String message) {
        super(ErrorCode.FILE_NOT_FOUND, message);
    }
}
