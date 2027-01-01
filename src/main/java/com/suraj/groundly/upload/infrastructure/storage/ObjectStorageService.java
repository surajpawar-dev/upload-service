package com.suraj.groundly.upload.infrastructure.storage;

import com.suraj.groundly.upload.dto.CompletedPartRequest;
import java.net.URL;
import java.time.Instant;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;

/** Where uploaded files are kept: S3 in every real environment, a local folder for development. */
public interface ObjectStorageService {

    default String buildObjectKey(String fileId, String fileName) {
        return ObjectKeys.of(fileId, fileName);
    }

    URL presignPutObject(String objectKey, String contentType);

    void uploadThroughBackend(String objectKey, String contentType, MultipartFile file);

    String initiateMultipartUpload(String objectKey, String contentType);

    URL presignUploadPart(String objectKey, String uploadId, int partNumber);

    void completeMultipartUpload(
            String objectKey, String uploadId, List<CompletedPartRequest> partRequests);

    boolean objectExists(String objectKey);

    Instant presignedUrlExpiresAt();
}
