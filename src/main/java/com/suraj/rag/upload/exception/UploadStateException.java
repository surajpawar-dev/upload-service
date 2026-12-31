package com.suraj.rag.upload.exception;

import com.suraj.rag.upload.platform.error.ApplicationException;

/** The upload cannot move to the requested state. */
public class UploadStateException extends ApplicationException {

    public UploadStateException(String message) {
        super(ErrorCode.UPLOAD_STATE_CONFLICT, message);
    }
}
