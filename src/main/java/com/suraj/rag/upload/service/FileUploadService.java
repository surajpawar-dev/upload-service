package com.suraj.rag.upload.service;

import com.suraj.rag.upload.common.constants.ApplicationConstants;
import com.suraj.rag.upload.common.enums.UploadStatus;
import com.suraj.rag.upload.common.enums.UploadStrategy;
import com.suraj.rag.upload.common.properties.UploadProperties;
import com.suraj.rag.upload.dto.*;
import com.suraj.rag.upload.exception.InvalidUploadRequestException;
import com.suraj.rag.upload.exception.ResourceNotFoundException;
import com.suraj.rag.upload.exception.UploadStateException;
import com.suraj.rag.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.rag.upload.infrastructure.opensearch.service.repo.FileMetadataRepository;
import com.suraj.rag.upload.infrastructure.storage.ObjectStorageService;
import com.suraj.rag.upload.platform.aop.Audited;
import com.suraj.rag.upload.security.CurrentUser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileUploadService {

    private static final Logger log = LoggerFactory.getLogger(FileUploadService.class);
    private static final int READ_BUFFER_BYTES = 8192;
    private static final String AUDIT_INITIATE = "upload.initiate";
    private static final String AUDIT_BACKEND_UPLOAD = "upload.backend";
    private static final String AUDIT_COMPLETE = "upload.complete";
    private static final String AUDIT_COMPLETE_MULTIPART = "upload.complete-multipart";

    private final UploadStrategyEngine strategyEngine;
    private final ObjectStorageService objectStorageService;
    private final FileMetadataRepository fileMetadataRepository;
    private final UploadEventPublisher uploadEventPublisher;
    private final UploadProperties uploadProperties;
    private final CurrentUser currentUser;
    private final Clock clock;

    public FileUploadService(
            UploadStrategyEngine strategyEngine,
            ObjectStorageService objectStorageService,
            FileMetadataRepository fileMetadataRepository,
            UploadEventPublisher uploadEventPublisher,
            UploadProperties uploadProperties,
            CurrentUser currentUser,
            Clock clock) {
        this.strategyEngine = strategyEngine;
        this.objectStorageService = objectStorageService;
        this.fileMetadataRepository = fileMetadataRepository;
        this.uploadEventPublisher = uploadEventPublisher;
        this.uploadProperties = uploadProperties;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Audited(action = AUDIT_INITIATE)
    public InitiateUploadResponse initiateUpload(InitiateUploadRequest request) {
        validateInitiateRequest(request);
        String owner = resolveOwner(request);
        FileDocument existingDocument =
                fileMetadataRepository
                        .findByIdempotencyKey(request.getIdempotencyKey())
                        .orElse(null);
        if (existingDocument != null) {
            if (!matchesExistingUpload(request, owner, existingDocument)) {
                throw new UploadStateException(
                        ApplicationConstants.ErrorMessage.IDEMPOTENCY_KEY_CONFLICT);
            }
            log.info(
                    "Idempotent upload initiate replayed fileId={} idempotencyKey={}",
                    existingDocument.getFileId(),
                    request.getIdempotencyKey());
            return buildInitiateResponse(existingDocument, existingDocument.getStrategy());
        }

        String fileId = UUID.randomUUID().toString();
        UploadStrategy strategy = strategyEngine.determine(request.getSize());
        String s3Key = objectStorageService.buildObjectKey(fileId, request.getFileName());
        Instant now = clock.instant();

        FileDocument document = new FileDocument();
        document.setFileId(fileId);
        document.setBookId(request.getBookId());
        document.setTitle(request.getTitle());
        document.setFileName(request.getFileName());
        document.setS3Key(s3Key);
        document.setChecksum(request.getChecksum());
        document.setContentType(request.getContentType());
        document.setSize(request.getSize());
        document.setUploadedBy(owner);
        document.setIdempotencyKey(request.getIdempotencyKey());
        document.setStatus(UploadStatus.PENDING);
        document.setStrategy(strategy);
        document.setCreatedAt(now);
        document.setUpdatedAt(now);

        log.info(
                "Upload initiated fileId={} strategy={} size={} contentType={}",
                fileId,
                strategy,
                request.getSize(),
                request.getContentType());

        InitiateUploadResponse response = buildInitiateResponse(document, strategy);
        fileMetadataRepository.save(document);
        return response;
    }

    @Audited(action = AUDIT_BACKEND_UPLOAD)
    public FileMetadataResponse uploadThroughBackend(String fileId, MultipartFile file) {
        FileDocument document = findDocument(fileId);
        if (document.getStatus() == UploadStatus.UPLOADED) {
            return toResponse(document);
        }
        if (document.getStrategy() != UploadStrategy.BACKEND) {
            throw new UploadStateException(
                    ApplicationConstants.ErrorMessage.BACKEND_UPLOAD_NOT_ALLOWED);
        }
        validateBackendFile(file);
        document.setChecksum(sha256(file));

        document.setStatus(UploadStatus.UPLOADING);
        document.setUpdatedAt(clock.instant());
        fileMetadataRepository.save(document);

        log.info("Backend upload started fileId={} size={}", fileId, file.getSize());
        try {
            objectStorageService.uploadThroughBackend(
                    document.getS3Key(), document.getContentType(), file);
            return markUploaded(document);
        } catch (RuntimeException ex) {
            markFailed(document);
            throw ex;
        }
    }

    @Audited(action = AUDIT_COMPLETE)
    public FileMetadataResponse completeUpload(String fileId) {
        FileDocument document = findDocument(fileId);
        if (document.getStatus() == UploadStatus.UPLOADED) {
            return toResponse(document);
        }
        if (document.getStrategy() == UploadStrategy.BACKEND) {
            throw new UploadStateException(
                    ApplicationConstants.ErrorMessage.BACKEND_UPLOAD_REQUIRED);
        }
        if (document.getStrategy() == UploadStrategy.MULTIPART) {
            throw new UploadStateException(
                    ApplicationConstants.ErrorMessage.MULTIPART_UPLOAD_REQUIRED);
        }
        verifyObjectExists(document);
        validateChecksumPresent(document);
        return markUploaded(document);
    }

    @Audited(action = AUDIT_COMPLETE_MULTIPART)
    public FileMetadataResponse completeMultipartUpload(
            String fileId, CompleteMultipartUploadRequest request) {
        FileDocument document = findDocument(fileId);
        if (document.getStatus() == UploadStatus.UPLOADED) {
            return toResponse(document);
        }
        if (document.getStrategy() != UploadStrategy.MULTIPART) {
            throw new UploadStateException(
                    ApplicationConstants.ErrorMessage.MULTIPART_UPLOAD_NOT_ALLOWED);
        }

        try {
            // A retry after a failed hand-off finds the object already assembled; S3 would reject
            // a second complete for the same upload id.
            if (!objectStorageService.objectExists(document.getS3Key())) {
                objectStorageService.completeMultipartUpload(
                        document.getS3Key(), document.getUploadId(), request.getParts());
            }
            verifyObjectExists(document);
            validateChecksumPresent(document);
            log.info(
                    "Multipart upload completed fileId={} partCount={}",
                    fileId,
                    request.getParts().size());
            return markUploaded(document);
        } catch (RuntimeException ex) {
            markFailed(document);
            throw ex;
        }
    }

    public FileMetadataResponse getMetadata(String fileId) {
        return toResponse(findDocument(fileId));
    }

    private InitiateUploadResponse buildInitiateResponse(
            FileDocument document, UploadStrategy strategy) {
        if (document.getStatus() == UploadStatus.UPLOADED) {
            return baseResponse(document).build();
        }
        return switch (strategy) {
            case BACKEND -> baseResponse(document).build();
            case DIRECT_S3 -> {
                URL uploadUrl =
                        objectStorageService.presignPutObject(
                                document.getS3Key(), document.getContentType());
                yield baseResponse(document).uploadUrl(uploadUrl.toString()).build();
            }
            case MULTIPART -> {
                String multipartUploadId = document.getUploadId();
                if (multipartUploadId == null || multipartUploadId.isBlank()) {
                    multipartUploadId =
                            objectStorageService.initiateMultipartUpload(
                                    document.getS3Key(), document.getContentType());
                    document.setUploadId(multipartUploadId);
                }
                final String uploadId = multipartUploadId;
                List<PartUploadUrlResponse> partUploadUrls =
                        IntStream.rangeClosed(
                                        1, strategyEngine.calculatePartCount(document.getSize()))
                                .mapToObj(
                                        partNumber ->
                                                PartUploadUrlResponse.builder()
                                                        .partNumber(partNumber)
                                                        .uploadUrl(
                                                                objectStorageService
                                                                        .presignUploadPart(
                                                                                document.getS3Key(),
                                                                                uploadId,
                                                                                partNumber)
                                                                        .toString())
                                                        .build())
                                .toList();

                yield baseResponse(document)
                        .uploadId(uploadId)
                        .partUploadUrls(partUploadUrls)
                        .build();
            }
        };
    }

    private InitiateUploadResponse.InitiateUploadResponseBuilder baseResponse(
            FileDocument document) {
        return InitiateUploadResponse.builder()
                .fileId(document.getFileId())
                .bookId(document.getBookId())
                .title(document.getTitle())
                .s3Key(document.getS3Key())
                .checksum(document.getChecksum())
                .status(document.getStatus())
                .strategy(document.getStrategy());
    }

    /**
     * Finds a file the caller may see. Someone else's file is reported as not found, so ids cannot
     * be probed.
     */
    private FileDocument findDocument(String fileId) {
        Optional<String> caller = currentUser.id();
        return fileMetadataRepository
                .findById(fileId)
                .filter(document -> caller.map(document.getUploadedBy()::equals).orElse(true))
                .orElseThrow(
                        () ->
                                new ResourceNotFoundException(
                                        ApplicationConstants.ErrorMessage.FILE_NOT_FOUND));
    }

    /** The signed-in person owns the upload; without sign-in the request names the owner. */
    private String resolveOwner(InitiateUploadRequest request) {
        return currentUser
                .id()
                .or(() -> Optional.ofNullable(request.getUploadedBy()).filter(id -> !id.isBlank()))
                .orElseThrow(
                        () ->
                                new InvalidUploadRequestException(
                                        ApplicationConstants.ErrorMessage.UPLOADED_BY_REQUIRED));
    }

    private void verifyObjectExists(FileDocument document) {
        if (!objectStorageService.objectExists(document.getS3Key())) {
            document.setStatus(UploadStatus.FAILED);
            document.setUpdatedAt(clock.instant());
            fileMetadataRepository.save(document);
            throw new ResourceNotFoundException(
                    ApplicationConstants.ErrorMessage.S3_OBJECT_NOT_FOUND);
        }
    }

    private void validateInitiateRequest(InitiateUploadRequest request) {
        if (!ApplicationConstants.Upload.PDF_CONTENT_TYPE.equalsIgnoreCase(request.getContentType())
                || !request.getFileName()
                        .toLowerCase(Locale.ROOT)
                        .endsWith(ApplicationConstants.Upload.PDF_EXTENSION)) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.ONLY_PDF_ALLOWED);
        }
        if (request.getSize() > uploadProperties.getMaxFileSizeBytes()) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.FILE_SIZE_EXCEEDED);
        }
    }

    private void validateBackendFile(MultipartFile file) {
        String contentType = file.getContentType();
        if (contentType == null
                || !ApplicationConstants.Upload.PDF_CONTENT_TYPE.equalsIgnoreCase(contentType)
                || file.isEmpty()
                || file.getSize() > uploadProperties.getMaxFileSizeBytes()
                || !isPdfFileName(file.getOriginalFilename())
                || !hasPdfHeader(file)) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.BACKEND_FILE_METADATA_MISMATCH);
        }
    }

    private boolean isPdfFileName(String fileName) {
        return fileName != null
                && fileName.toLowerCase(Locale.ROOT)
                        .endsWith(ApplicationConstants.Upload.PDF_EXTENSION);
    }

    private boolean hasPdfHeader(MultipartFile file) {
        byte[] expectedHeader =
                ApplicationConstants.Upload.PDF_MAGIC_HEADER.getBytes(StandardCharsets.US_ASCII);
        byte[] actualHeader = new byte[expectedHeader.length];
        try (InputStream inputStream = file.getInputStream()) {
            int bytesRead = inputStream.read(actualHeader);
            return bytesRead == expectedHeader.length
                    && Arrays.equals(expectedHeader, actualHeader);
        } catch (IOException ex) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.BACKEND_FILE_METADATA_MISMATCH);
        }
    }

    private boolean matchesExistingUpload(
            InitiateUploadRequest request, String owner, FileDocument document) {
        return document.getBookId().equals(request.getBookId())
                && document.getTitle().equals(request.getTitle())
                && document.getFileName().equals(request.getFileName())
                && document.getContentType().equals(request.getContentType())
                && document.getSize().equals(request.getSize())
                && document.getUploadedBy().equals(owner)
                && Objects.equals(document.getChecksum(), request.getChecksum());
    }

    private FileMetadataResponse markUploaded(FileDocument document) {
        // Hand the file to processing first. If that fails the upload is not marked UPLOADED, so
        // the client can call complete again and the hand-off is retried. Processing ignores
        // duplicate hand-offs for the same file id.
        uploadEventPublisher.publishUploadCompleted(document);
        document.setStatus(UploadStatus.UPLOADED);
        document.setUpdatedAt(clock.instant());
        fileMetadataRepository.save(document);
        log.info("Upload completed fileId={}", document.getFileId());
        return toResponse(document);
    }

    private void markFailed(FileDocument document) {
        document.setStatus(UploadStatus.FAILED);
        document.setUpdatedAt(clock.instant());
        fileMetadataRepository.save(document);
        log.warn("Upload failed fileId={}", document.getFileId());
    }

    private void validateChecksumPresent(FileDocument document) {
        if (document.getChecksum() == null || document.getChecksum().isBlank()) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.CHECKSUM_REQUIRED);
        }
    }

    private String sha256(MultipartFile file) {
        try (InputStream inputStream = file.getInputStream()) {
            MessageDigest digest =
                    MessageDigest.getInstance(ApplicationConstants.Upload.CHECKSUM_ALGORITHM);
            byte[] buffer = new byte[READ_BUFFER_BYTES];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            byte[] hash = digest.digest();
            return HexFormat.of().formatHex(hash);
        } catch (IOException ex) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.BACKEND_FILE_METADATA_MISMATCH);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(
                    ApplicationConstants.Upload.CHECKSUM_ALGORITHM + " is not available", ex);
        }
    }

    private FileMetadataResponse toResponse(FileDocument document) {
        return FileMetadataResponse.builder()
                .fileId(document.getFileId())
                .fileName(document.getFileName())
                .bookId(document.getBookId())
                .title(document.getTitle())
                .s3Key(document.getS3Key())
                .checksum(document.getChecksum())
                .contentType(document.getContentType())
                .size(document.getSize())
                .status(document.getStatus())
                .strategy(document.getStrategy())
                .uploadedBy(document.getUploadedBy())
                .idempotencyKey(document.getIdempotencyKey())
                .createdAt(document.getCreatedAt())
                .updatedAt(document.getUpdatedAt())
                .build();
    }
}
