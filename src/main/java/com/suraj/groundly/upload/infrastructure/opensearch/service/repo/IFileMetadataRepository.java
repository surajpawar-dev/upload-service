package com.suraj.groundly.upload.infrastructure.opensearch.service.repo;

import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

public interface IFileMetadataRepository
        extends ElasticsearchRepository<FileDocument, String>, FileMetadataRepository {

    @Override
    Optional<FileDocument> findByIdempotencyKey(String idempotencyKey);

    @Override
    long countByUploadedByAndCreatedAtGreaterThanEqual(String uploadedBy, Instant since);
}
