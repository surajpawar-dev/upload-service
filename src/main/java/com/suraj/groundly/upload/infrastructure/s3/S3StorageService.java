package com.suraj.groundly.upload.infrastructure.s3;

import com.suraj.groundly.upload.common.constants.ApplicationConstants;
import com.suraj.groundly.upload.common.constants.ApplicationConstants.ErrorMessage;
import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.CompletedPartRequest;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.StorageException;
import com.suraj.groundly.upload.infrastructure.resilience.ResilienceNames;
import com.suraj.groundly.upload.infrastructure.resilience.ResilientCalls;
import com.suraj.groundly.upload.infrastructure.storage.ObjectStorageService;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

@Service
@ConditionalOnProperty(
        prefix = ApplicationConstants.Aws.S3_PROPERTY_PREFIX,
        name = ApplicationConstants.Property.ENABLED,
        havingValue = ApplicationConstants.TRUE,
        matchIfMissing = true)
public class S3StorageService implements ObjectStorageService {

    /** A ranged read from the first byte; the last byte's index follows. */
    private static final String RANGE_PREFIX = "bytes=0-";

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final S3Properties s3Properties;
    private final UploadProperties uploadProperties;
    private final ResilientCalls resilientCalls;

    public S3StorageService(
            S3Client s3Client,
            S3Presigner s3Presigner,
            S3Properties s3Properties,
            UploadProperties uploadProperties,
            ResilientCalls resilientCalls) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
        this.s3Properties = s3Properties;
        this.uploadProperties = uploadProperties;
        this.resilientCalls = resilientCalls;
    }

    @Override
    public URL presignPutObject(String s3Key, String contentType, long contentLength) {
        PutObjectPresignRequest presignRequest =
                PutObjectPresignRequest.builder()
                        .signatureDuration(signatureDuration())
                        .putObjectRequest(
                                put ->
                                        put.bucket(bucketName())
                                                .key(s3Key)
                                                .contentType(contentType)
                                                .contentLength(contentLength))
                        .build();

        PresignedPutObjectRequest presignedRequest = s3Presigner.presignPutObject(presignRequest);
        return presignedRequest.url();
    }

    @Override
    public void uploadThroughBackend(String s3Key, String contentType, MultipartFile file) {
        PutObjectRequest request =
                PutObjectRequest.builder()
                        .bucket(bucketName())
                        .key(s3Key)
                        .contentType(contentType)
                        .contentLength(file.getSize())
                        .build();

        withS3(
                () ->
                        s3Client.putObject(
                                request, RequestBody.fromInputStream(open(file), file.getSize())));
    }

    @Override
    public String initiateMultipartUpload(String s3Key, String contentType) {
        CreateMultipartUploadRequest request =
                CreateMultipartUploadRequest.builder()
                        .bucket(bucketName())
                        .key(s3Key)
                        .contentType(contentType)
                        .build();
        return withS3(() -> s3Client.createMultipartUpload(request).uploadId());
    }

    @Override
    public URL presignUploadPart(String s3Key, String uploadId, int partNumber, long partLength) {
        UploadPartPresignRequest request =
                UploadPartPresignRequest.builder()
                        .signatureDuration(signatureDuration())
                        .uploadPartRequest(
                                uploadPartRequest ->
                                        uploadPartRequest
                                                .bucket(bucketName())
                                                .key(s3Key)
                                                .uploadId(uploadId)
                                                .partNumber(partNumber)
                                                .contentLength(partLength))
                        .build();

        PresignedUploadPartRequest presignedRequest = s3Presigner.presignUploadPart(request);
        return presignedRequest.url();
    }

    @Override
    public void completeMultipartUpload(
            String s3Key, String uploadId, List<CompletedPartRequest> partRequests) {
        List<CompletedPart> completedParts =
                partRequests.stream()
                        .sorted(Comparator.comparing(CompletedPartRequest::getPartNumber))
                        .map(
                                part ->
                                        CompletedPart.builder()
                                                .partNumber(part.getPartNumber())
                                                .eTag(part.getETag())
                                                .build())
                        .toList();

        CompleteMultipartUploadRequest request =
                CompleteMultipartUploadRequest.builder()
                        .bucket(bucketName())
                        .key(s3Key)
                        .uploadId(uploadId)
                        .multipartUpload(upload -> upload.parts(completedParts))
                        .build();

        try {
            withS3(() -> s3Client.completeMultipartUpload(request));
        } catch (S3Exception ex) {
            throw new InvalidUploadRequestException(ErrorMessage.MULTIPART_PARTS_INVALID);
        }
    }

    @Override
    public boolean objectExists(String s3Key) {
        HeadObjectRequest request =
                HeadObjectRequest.builder().bucket(bucketName()).key(s3Key).build();
        return withS3(
                () -> {
                    try {
                        s3Client.headObject(request);
                        return true;
                    } catch (NoSuchKeyException ex) {
                        return false;
                    } catch (S3Exception ex) {
                        // HeadObject has no response body, so a missing key arrives as a 404.
                        if (ex.statusCode() == HttpStatus.NOT_FOUND.value()) {
                            return false;
                        }
                        throw ex;
                    }
                });
    }

    @Override
    public long objectSize(String s3Key) {
        HeadObjectRequest request =
                HeadObjectRequest.builder().bucket(bucketName()).key(s3Key).build();
        return withS3(() -> s3Client.headObject(request).contentLength());
    }

    @Override
    public byte[] readHead(String s3Key, int bytes) {
        GetObjectRequest request =
                GetObjectRequest.builder()
                        .bucket(bucketName())
                        .key(s3Key)
                        .range(RANGE_PREFIX + (bytes - 1))
                        .build();
        return withS3(() -> s3Client.getObjectAsBytes(request).asByteArray());
    }

    @Override
    public InputStream openObject(String s3Key) {
        GetObjectRequest request =
                GetObjectRequest.builder().bucket(bucketName()).key(s3Key).build();
        return withS3(() -> s3Client.getObject(request));
    }

    @Override
    public void deleteObject(String s3Key) {
        DeleteObjectRequest request =
                DeleteObjectRequest.builder().bucket(bucketName()).key(s3Key).build();
        withS3(() -> s3Client.deleteObject(request));
    }

    @Override
    public Instant presignedUrlExpiresAt() {
        return Instant.now().plus(signatureDuration());
    }

    private Duration signatureDuration() {
        return Duration.ofMinutes(uploadProperties.getPresignedUrlExpirationMinutes());
    }

    private String bucketName() {
        return s3Properties.getS3().getBucketName();
    }

    /**
     * Runs an S3 call with retries and the circuit breaker. A 4xx from S3 is passed on as an {@link
     * S3Exception}; anything else that still fails becomes a {@link StorageException}.
     */
    private <T> T withS3(Supplier<T> call) {
        try {
            return resilientCalls.call(ResilienceNames.S3, call);
        } catch (CallNotPermittedException ex) {
            throw new StorageException(ErrorMessage.STORAGE_CIRCUIT_OPEN, ex);
        } catch (S3Exception ex) {
            if (ex.statusCode() < HttpStatus.INTERNAL_SERVER_ERROR.value()
                    && ex.statusCode() != HttpStatus.FORBIDDEN.value()) {
                throw ex;
            }
            throw new StorageException(ErrorMessage.STORAGE_FAILED, ex);
        } catch (SdkException | UncheckedIOException ex) {
            throw new StorageException(ErrorMessage.STORAGE_FAILED, ex);
        }
    }

    private static InputStream open(MultipartFile file) {
        try {
            return file.getInputStream();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
