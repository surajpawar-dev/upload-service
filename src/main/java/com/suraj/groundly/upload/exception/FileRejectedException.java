package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** The file failed a content or virus check and was not kept. */
public class FileRejectedException extends ApplicationException {

    public FileRejectedException(String message) {
        super(ErrorCode.FILE_REJECTED, message);
    }
}
