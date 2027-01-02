package com.suraj.groundly.upload.service;

import com.suraj.groundly.upload.common.constants.ApplicationConstants;
import com.suraj.groundly.upload.common.enums.SupportedFileType;
import com.suraj.groundly.upload.common.enums.UploadStatus;
import com.suraj.groundly.upload.common.enums.UploadStrategy;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.*;
import com.suraj.groundly.upload.exception.FileRejectedException;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.ResourceNotFoundException;
import com.suraj.groundly.upload.exception.StorageException;
import com.suraj.groundly.upload.exception.UploadStateException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.opensearch.service.repo.FileMetadataRepository;
import com.suraj.groundly.upload.infrastructure.scan.ScanVerdict;
import com.suraj.groundly.upload.infrastructure.scan.VirusScanner;
import com.suraj.groundly.upload.infrastructure.storage.ObjectStorageService;
import com.suraj.groundly.upload.platform.aop.Audited;
import com.suraj.groundly.upload.service.usage.UploadCaller;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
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
    private final UploadCaller caller;
    private final VirusScanner virusScanner;
    private final Clock clock;

    public FileUploadService(
            UploadStrategyEngine strategyEngine,
            ObjectStorageService objectStorageService,
            FileMetadataRepository fileMetadataRepository,
            UploadEventPublisher uploadEventPublisher,
            UploadProperties uploadProperties,
            UploadCaller caller,
            VirusScanner virusScanner,
            Clock clock) {
        this.strategyEngine = strategyEngine;
        this.objectStorageService = objectStorageService;
        this.fileMetadataRepository = fileMetadataRepository;
        this.uploadEventPublisher = uploadEventPublisher;
        this.uploadProperties = uploadProperties;
        this.caller = caller;
        this.virusScanner = virusScanner;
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

        caller.checkCanUpload(owner, request.getSize());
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
        rejectIfInfected(scan(file), document);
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
        inspectStoredFile(document);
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
            inspectStoredFile(document);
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
                                document.getS3Key(), document.getContentType(), document.getSize());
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
                                                                                partNumber,
                                                                                strategyEngine
                                                                                        .partLength(
                                                                                                document
                                                                                                        .getSize(),
                                                                                                partNumber))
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
        Optional<String> callerId = caller.id();
        return fileMetadataRepository
                .findById(fileId)
                .filter(document -> callerId.map(document.getUploadedBy()::equals).orElse(true))
                .orElseThrow(
                        () ->
                                new ResourceNotFoundException(
                                        ApplicationConstants.ErrorMessage.FILE_NOT_FOUND));
    }

    /** The signed-in person owns the upload; without sign-in the request names the owner. */
    private String resolveOwner(InitiateUploadRequest request) {
        return caller.id()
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

    /**
     * A file sent straight to S3 never passed through this service, so it is checked here before it
     * is handed on: its size and first bytes must match what was declared, and the virus scanner
     * must find it clean. A file that fails is removed from storage.
     */
    private void inspectStoredFile(FileDocument document) {
        String key = document.getS3Key();
        boolean sizeMatches = objectStorageService.objectSize(key) == document.getSize();
        boolean kindMatches =
                sizeMatches
                        && SupportedFileType.of(document.getFileName(), document.getContentType())
                                .map(
                                        type ->
                                                type.matchesContent(
                                                        objectStorageService.readHead(
                                                                key,
                                                                SupportedFileType.SNIFF_BYTES)))
                                .orElse(false);
        if (!kindMatches) {
            log.warn(
                    "Stored file does not match its declared type or size fileId={}",
                    document.getFileId());
            reject(document, ApplicationConstants.ErrorMessage.STORED_FILE_MISMATCH);
        }
        ScanVerdict verdict;
        try (InputStream content = objectStorageService.openObject(key)) {
            verdict = virusScanner.scan(content);
        } catch (IOException ex) {
            throw new StorageException(ApplicationConstants.ErrorMessage.STORAGE_FAILED, ex);
        }
        if (!verdict.clean()) {
            log.warn(
                    "Virus scanner flagged fileId={} threat={}",
                    document.getFileId(),
                    verdict.threat());
            reject(document, ApplicationConstants.ErrorMessage.FILE_INFECTED);
        }
    }

    private void reject(FileDocument document, String message) {
        objectStorageService.deleteObject(document.getS3Key());
        markFailed(document);
        throw new FileRejectedException(message);
    }

    private ScanVerdict scan(MultipartFile file) {
        try (InputStream content = file.getInputStream()) {
            return virusScanner.scan(content);
        } catch (IOException ex) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.BACKEND_FILE_METADATA_MISMATCH);
        }
    }

    private void rejectIfInfected(ScanVerdict verdict, FileDocument document) {
        if (!verdict.clean()) {
            log.warn(
                    "Virus scanner flagged fileId={} threat={}",
                    document.getFileId(),
                    verdict.threat());
            markFailed(document);
            throw new FileRejectedException(ApplicationConstants.ErrorMessage.FILE_INFECTED);
        }
    }

    private void validateInitiateRequest(InitiateUploadRequest request) {
        if (SupportedFileType.of(request.getFileName(), request.getContentType()).isEmpty()) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.UNSUPPORTED_FILE_TYPE);
        }
        if (request.getSize() > uploadProperties.getMaxFileSizeBytes()) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.FILE_SIZE_EXCEEDED);
        }
    }

    private void validateBackendFile(MultipartFile file) {
        Optional<SupportedFileType> fileType =
                SupportedFileType.of(file.getOriginalFilename(), file.getContentType());
        if (fileType.isEmpty()
                || file.isEmpty()
                || file.getSize() > uploadProperties.getMaxFileSizeBytes()
                || !fileType.get().matchesContent(head(file))) {
            throw new InvalidUploadRequestException(
                    ApplicationConstants.ErrorMessage.BACKEND_FILE_METADATA_MISMATCH);
        }
    }

    private byte[] head(MultipartFile file) {
        try (InputStream inputStream = file.getInputStream()) {
            return inputStream.readNBytes(SupportedFileType.SNIFF_BYTES);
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
