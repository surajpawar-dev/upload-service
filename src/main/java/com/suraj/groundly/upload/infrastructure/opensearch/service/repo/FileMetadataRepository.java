package com.suraj.groundly.upload.infrastructure.opensearch.service.repo;

import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import java.time.Instant;
import java.util.Optional;

public interface FileMetadataRepository {

    Optional<FileDocument> findById(String fileId);

    Optional<FileDocument> findByIdempotencyKey(String idempotencyKey);

    FileDocument save(FileDocument document);

    /** Uploads this person started at or after the given time. */
    long countByUploadedByAndCreatedAtGreaterThanEqual(String uploadedBy, Instant since);
}
