package com.suraj.groundly.upload.dto;

import java.time.Instant;

/**
 * Where a person stands against their upload limits. A limit of 0 means there is none.
 *
 * @param uploadsToday files started today
 * @param uploadLimit files allowed each day
 * @param storageBytes size of the files they keep
 * @param storageLimitBytes total size allowed
 * @param resetsAt when today's upload count starts again
 * @param maxFileSizeBytes the largest single file allowed, so the UI can refuse a larger one before
 *     sending anything
 */
public record UploadUsageResponse(
        long uploadsToday,
        int uploadLimit,
        long storageBytes,
        long storageLimitBytes,
        Instant resetsAt,
        long maxFileSizeBytes) {}
