package com.suraj.groundly.upload.infrastructure.storage;

import com.suraj.groundly.upload.common.constants.ApplicationConstants;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.CompletedPartRequest;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.UploadStateException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
@ConditionalOnProperty(
        prefix = ApplicationConstants.Aws.S3_PROPERTY_PREFIX,
        name = ApplicationConstants.Property.ENABLED,
        havingValue = "false")
public class LocalObjectStorageService implements ObjectStorageService {

    private static final String LOCAL_UPLOAD_ID_PREFIX = "local-";
    private static final String PART_SUFFIX = ".part-";
    private static final String FILE_URL_PREFIX = "file:///";
    private static final String MULTIPART_NEEDS_S3 =
            "Multipart upload requires S3. Set AWS_S3_ENABLED=true for multipart uploads.";
    private static final String INVALID_KEY = "Invalid object key";
    private static final String INVALID_URL = "Invalid local object URL";

    private final Path storageDirectory;
    private final UploadProperties uploadProperties;
    private final Clock clock;

    public LocalObjectStorageService(
            @Value("${storage.local.directory:./data/uploads}") Path storageDirectory,
            UploadProperties uploadProperties,
            Clock clock) {
        this.storageDirectory = storageDirectory.toAbsolutePath().normalize();
        this.uploadProperties = uploadProperties;
        this.clock = clock;
    }

    @Override
    public URL presignPutObject(String objectKey, String contentType, long contentLength) {
        return localUrl(objectKey);
    }

    @Override
    public void uploadThroughBackend(String objectKey, String contentType, MultipartFile file) {
        Path destination = resolveObjectPath(objectKey);
        try {
            Files.createDirectories(destination.getParent());
            file.transferTo(destination);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public String initiateMultipartUpload(String objectKey, String contentType) {
        return LOCAL_UPLOAD_ID_PREFIX + clock.millis();
    }

    @Override
    public URL presignUploadPart(
            String objectKey, String uploadId, int partNumber, long partLength) {
        return localUrl(objectKey + PART_SUFFIX + partNumber);
    }

    @Override
    public void completeMultipartUpload(
            String objectKey, String uploadId, List<CompletedPartRequest> partRequests) {
        throw new UploadStateException(MULTIPART_NEEDS_S3);
    }

    @Override
    public boolean objectExists(String objectKey) {
        return Files.isRegularFile(resolveObjectPath(objectKey));
    }

    @Override
    public long objectSize(String objectKey) {
        try {
            return Files.size(resolveObjectPath(objectKey));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public byte[] readHead(String objectKey, int bytes) {
        try (InputStream in = Files.newInputStream(resolveObjectPath(objectKey))) {
            return in.readNBytes(bytes);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public InputStream openObject(String objectKey) {
        try {
            return Files.newInputStream(resolveObjectPath(objectKey));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        try {
            Files.deleteIfExists(resolveObjectPath(objectKey));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @Override
    public Instant presignedUrlExpiresAt() {
        return clock.instant()
                .plus(Duration.ofMinutes(uploadProperties.getPresignedUrlExpirationMinutes()));
    }

    private Path resolveObjectPath(String objectKey) {
        Path resolved = storageDirectory.resolve(objectKey).normalize();
        if (!resolved.startsWith(storageDirectory)) {
            throw new InvalidUploadRequestException(INVALID_KEY);
        }
        return resolved;
    }

    private URL localUrl(String objectKey) {
        try {
            return URI.create(
                            FILE_URL_PREFIX
                                    + resolveObjectPath(objectKey).toString().replace("\\", "/"))
                    .toURL();
        } catch (MalformedURLException ex) {
            throw new IllegalStateException(INVALID_URL, ex);
        }
    }
}
