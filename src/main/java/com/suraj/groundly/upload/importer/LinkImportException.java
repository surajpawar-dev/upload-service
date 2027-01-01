package com.suraj.groundly.upload.importer;

import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.platform.error.ApplicationException;

/** A link that cannot be imported, with a message that tells the person what to do. */
public class LinkImportException extends ApplicationException {

    public LinkImportException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    static LinkImportException notAllowed(String message) {
        return new LinkImportException(ErrorCode.LINK_NOT_ALLOWED, message);
    }

    static LinkImportException failed(String message) {
        return new LinkImportException(ErrorCode.LINK_IMPORT_FAILED, message);
    }
}
