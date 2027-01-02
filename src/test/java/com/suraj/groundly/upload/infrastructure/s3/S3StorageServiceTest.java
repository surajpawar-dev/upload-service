package com.suraj.groundly.upload.infrastructure.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.CompletedPartRequest;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.StorageException;
import com.suraj.groundly.upload.infrastructure.resilience.TestResilience;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.URL;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class S3StorageServiceTest {

    private static final String KEY = "file-1/notes.pdf";

    private final S3Client s3 = mock(S3Client.class);
    private final S3Presigner presigner =
            S3Presigner.builder()
                    .region(Region.EU_NORTH_1)
                    .credentialsProvider(
                            StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create("key", "secret")))
                    .build();
    private final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();
    private final S3StorageService storage =
            new S3StorageService(
                    s3,
                    presigner,
                    properties(),
                    new UploadProperties(),
                    TestResilience.calls(breakers));

    @AfterEach
    void closePresigner() {
        presigner.close();
    }

    @Test
    void keysKeepOnlySafeCharacters() {
        assertThat(storage.buildObjectKey("file-1", "My Notes (v2).PDF"))
                .isEqualTo("file-1/my-notes--v2-.pdf");
    }

    @Test
    void putLinksAreSignedForTheBucketKeyAndSize() {
        URL url = storage.presignPutObject(KEY, "application/pdf", 1234);

        assertThat(url.toString())
                .contains("documents")
                .contains("notes.pdf")
                .contains("X-Amz-Signature")
                .containsPattern("X-Amz-SignedHeaders=[^&]*content-length");
        assertThat(storage.presignedUrlExpiresAt()).isAfter(Instant.now());
    }

    @Test
    void partLinksCarryTheUploadIdAndPartNumber() {
        URL url = storage.presignUploadPart(KEY, "upload-1", 2, 5_242_880);

        assertThat(url.toString())
                .contains("uploadId=upload-1")
                .contains("partNumber=2")
                .containsPattern("X-Amz-SignedHeaders=[^&]*content-length");
    }

    @Test
    void backendUploadsAreRetriedOnNetworkFailure() {
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(SdkClientException.create("reset"))
                .thenReturn(null);

        storage.uploadThroughBackend(KEY, "application/pdf", pdf());

        verify(s3, times(2)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void aFileThatCannotBeReadIsAStorageFailure() throws IOException {
        MultipartFile broken = mock(MultipartFile.class);
        when(broken.getSize()).thenReturn(3L);
        when(broken.getInputStream()).thenThrow(new IOException("gone"));

        assertThatThrownBy(() -> storage.uploadThroughBackend(KEY, "application/pdf", broken))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void multipartUploadsReturnTheUploadId() {
        when(s3.createMultipartUpload(any(CreateMultipartUploadRequest.class)))
                .thenReturn(CreateMultipartUploadResponse.builder().uploadId("upload-9").build());

        assertThat(storage.initiateMultipartUpload(KEY, "application/pdf")).isEqualTo("upload-9");
    }

    @Test
    void partsAreSentInOrder() {
        storage.completeMultipartUpload(KEY, "upload-1", List.of(part(2, "b"), part(1, "a")));

        ArgumentCaptor<CompleteMultipartUploadRequest> request =
                ArgumentCaptor.forClass(CompleteMultipartUploadRequest.class);
        verify(s3).completeMultipartUpload(request.capture());
        assertThat(request.getValue().multipartUpload().parts())
                .extracting(p -> p.partNumber())
                .containsExactly(1, 2);
    }

    @Test
    void partsThatDoNotMatchAreTheCallersMistake() {
        when(s3.completeMultipartUpload(any(CompleteMultipartUploadRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(400).message("InvalidPart").build());

        List<CompletedPartRequest> parts = List.of(part(1, "a"));

        assertThatThrownBy(() -> storage.completeMultipartUpload(KEY, "upload-1", parts))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void existenceChecksTreatAMissingKeyAsFalse() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().build())
                .thenThrow(NoSuchKeyException.builder().build())
                .thenThrow(S3Exception.builder().statusCode(404).build());

        assertThat(storage.objectExists(KEY)).isTrue();
        assertThat(storage.objectExists(KEY)).isFalse();
        assertThat(storage.objectExists(KEY)).isFalse();
    }

    @Test
    void serverErrorsAndDeniedAccessBecomeStorageFailures() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).build())
                .thenThrow(S3Exception.builder().statusCode(500).build())
                .thenThrow(S3Exception.builder().statusCode(403).build());

        assertThatThrownBy(() -> storage.objectExists(KEY)).isInstanceOf(StorageException.class);
        assertThatThrownBy(() -> storage.objectExists(KEY)).isInstanceOf(StorageException.class);
    }

    @Test
    void anOpenBreakerIsReportedAsStorageUnavailable() {
        breakers.circuitBreaker("s3").transitionToOpenState();

        assertThatThrownBy(() -> storage.objectExists(KEY))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("paused");
    }

    private static S3Properties properties() {
        S3Properties properties = new S3Properties();
        properties.getS3().setBucketName("documents");
        return properties;
    }

    private static CompletedPartRequest part(int number, String eTag) {
        CompletedPartRequest part = new CompletedPartRequest();
        part.setPartNumber(number);
        part.setETag(eTag);
        return part;
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "notes.pdf", "application/pdf", new byte[] {1, 2, 3});
    }
}
