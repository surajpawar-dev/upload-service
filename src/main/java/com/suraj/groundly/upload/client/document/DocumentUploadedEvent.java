package com.suraj.groundly.upload.client.document;

import java.time.Instant;

/**
 * Message sent to the document-uploaded queue once a file is stored in S3. {@code ownerId} is the
 * person who uploaded it, so later services can limit search and answers to their own files.
 */
public record DocumentUploadedEvent(
        String documentId,
        String fileName,
        String contentType,
        Long sizeBytes,
        String s3Bucket,
        String s3Key,
        String checksum,
        String language,
        String ownerId,
        Instant uploadedAt,
        String title) {}
