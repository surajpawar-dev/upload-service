package com.suraj.groundly.upload.exception;

import com.suraj.groundly.upload.platform.error.ApiErrorCode;
import org.springframework.http.HttpStatus;

/** Errors this service returns, each with its HTTP status and title. */
public enum ErrorCode implements ApiErrorCode {
    FILE_NOT_FOUND(HttpStatus.NOT_FOUND, "File not found"),
    INVALID_UPLOAD(HttpStatus.BAD_REQUEST, "Invalid upload"),
    UPLOAD_STATE_CONFLICT(HttpStatus.CONFLICT, "Upload is in another state"),
    STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "File storage is unavailable"),
    METADATA_STORE_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE, "File metadata store is unavailable"),
    EVENT_PUBLISH_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "File could not be sent for processing"),
    UPLOAD_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "Daily upload limit reached"),
    STORAGE_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "Storage limit reached"),
    TOO_MANY_UPLOADS(HttpStatus.TOO_MANY_REQUESTS, "Too many uploads at once"),
    TOO_MANY_IMPORTS(HttpStatus.TOO_MANY_REQUESTS, "Too many imports at once"),
    LINK_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "This link can't be imported"),
    LINK_IMPORT_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "The link could not be imported"),
    LINK_IMPORT_DISABLED(HttpStatus.NOT_FOUND, "Importing from links is turned off"),
    FILE_REJECTED(HttpStatus.UNPROCESSABLE_ENTITY, "The file was rejected"),
    VIRUS_SCAN_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The virus scanner is unavailable");

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String title() {
        return title;
    }
}
