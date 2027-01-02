package com.suraj.groundly.upload.infrastructure.scan;

import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.platform.error.ApplicationException;

/** The virus scanner could not be reached or gave no answer, so the file is not kept. */
public class VirusScanUnavailableException extends ApplicationException {

    public VirusScanUnavailableException(String detail, Throwable cause) {
        super(ErrorCode.VIRUS_SCAN_UNAVAILABLE, detail, cause);
    }

    public VirusScanUnavailableException(String detail) {
        super(ErrorCode.VIRUS_SCAN_UNAVAILABLE, detail);
    }
}
