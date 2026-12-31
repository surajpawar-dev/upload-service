package com.suraj.rag.upload.client.document;

import java.time.Instant;

/** Message sent to the document-uploaded queue once a file is stored in S3. */
public record DocumentUploadedEvent(
        String documentId,
        String fileName,
        String contentType,
        Long sizeBytes,
        String s3Bucket,
        String s3Key,
        String checksum,
        String language,
        Instant uploadedAt) {}
