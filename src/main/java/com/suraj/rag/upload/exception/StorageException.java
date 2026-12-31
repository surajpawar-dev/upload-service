package com.suraj.rag.upload.exception;

import com.suraj.rag.upload.platform.error.ApplicationException;

/** File storage could not be reached, even after retries. */
public class StorageException extends ApplicationException {

    public StorageException(String message, Throwable cause) {
        super(ErrorCode.STORAGE_UNAVAILABLE, message, cause);
    }
}
