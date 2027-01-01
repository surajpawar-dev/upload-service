package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** File storage could not be reached, even after retries. */
public class StorageException extends ApplicationException {

    public StorageException(String message, Throwable cause) {
        super(ErrorCode.STORAGE_UNAVAILABLE, message, cause);
    }
}
