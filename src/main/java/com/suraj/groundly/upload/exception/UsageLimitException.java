package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApplicationException;

/** A person reached one of their upload limits. */
public class UsageLimitException extends ApplicationException {

    public UsageLimitException(ErrorCode code, String detail) {
        super(code, detail);
    }
}
