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
 */
public record UploadUsageResponse(
        long uploadsToday,
        int uploadLimit,
        long storageBytes,
        long storageLimitBytes,
        Instant resetsAt) {}
