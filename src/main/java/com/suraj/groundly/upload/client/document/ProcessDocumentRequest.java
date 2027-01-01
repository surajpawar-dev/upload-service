package com.suraj.groundly.upload.client.document;

/**
 * Body of the processing service's {@code POST /documents/process}. {@code documentId} is the
 * upload file id, so every service uses the same id for a document.
 */
public record ProcessDocumentRequest(
        String fileName,
        String s3Bucket,
        String s3Key,
        String checksum,
        String language,
        String documentId,
        String ownerId,
        Long sizeBytes,
        String title) {}
