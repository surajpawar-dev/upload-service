package com.suraj.groundly.upload.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.suraj.groundly.upload.common.enums.UploadStatus;
import com.suraj.groundly.upload.common.enums.UploadStrategy;
import com.suraj.groundly.upload.common.properties.JwtSecurityProperties;
import com.suraj.groundly.upload.config.SecurityConfig;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import com.suraj.groundly.upload.dto.InitiateUploadResponse;
import com.suraj.groundly.upload.dto.UploadUsageResponse;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.exception.FileRejectedException;
import com.suraj.groundly.upload.exception.ResourceNotFoundException;
import com.suraj.groundly.upload.exception.TooManyRequestsException;
import com.suraj.groundly.upload.exception.UploadStateException;
import com.suraj.groundly.upload.exception.UsageLimitException;
import com.suraj.groundly.upload.platform.config.PlatformWebConfig;
import com.suraj.groundly.upload.platform.security.ProblemSecurityHandlers;
import com.suraj.groundly.upload.service.FileUploadService;
import com.suraj.groundly.upload.service.usage.UsageLimitService;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(FileUploadController.class)
@Import({SecurityConfig.class, ProblemSecurityHandlers.class, PlatformWebConfig.class})
@EnableConfigurationProperties(JwtSecurityProperties.class)
class FileUploadControllerTest {

    private static final String START =
            """
            {"bookId":"b","title":"Notes","fileName":"notes.pdf","contentType":"application/pdf",
             "size":10,"uploadedBy":"user-1","idempotencyKey":"k1"}
            """;

    @Autowired private MockMvc mvc;

    @MockitoBean private FileUploadService service;
    @MockitoBean private UsageLimitService usageLimits;

    @Test
    void startingAnUploadReturns201() throws Exception {
        when(service.initiateUpload(any()))
                .thenReturn(
                        InitiateUploadResponse.builder()
                                .fileId("file-1")
                                .status(UploadStatus.PENDING)
                                .strategy(UploadStrategy.BACKEND)
                                .build());

        mvc.perform(
                        post("/api/uploads/initiate")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(START))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileId").value("file-1"))
                .andExpect(header().exists("X-Correlation-Id"));
    }

    @Test
    void aBadRequestIsAProblemWithTheField() throws Exception {
        mvc.perform(
                        post("/api/uploads/initiate")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"title\":\"Notes\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void anUnknownFileIs404() throws Exception {
        when(service.getMetadata("missing"))
                .thenThrow(new ResourceNotFoundException("File metadata was not found"));

        mvc.perform(get("/api/uploads/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FILE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("File metadata was not found"));
    }

    @Test
    void aSmallFileIsUploadedThroughTheBackend() throws Exception {
        when(service.uploadThroughBackend(eq("file-1"), any())).thenReturn(uploaded());

        mvc.perform(
                        multipart("/api/uploads/file-1/content")
                                .file(
                                        new MockMultipartFile(
                                                "file",
                                                "notes.pdf",
                                                "application/pdf",
                                                new byte[] {1})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UPLOADED"));
    }

    @Test
    void completingTheWrongKindOfUploadIs409() throws Exception {
        when(service.completeUpload("file-1"))
                .thenThrow(new UploadStateException("Use multipart complete"));

        mvc.perform(post("/api/uploads/file-1/complete"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("UPLOAD_STATE_CONFLICT"));
    }

    @Test
    void aFailedHandOffIs503SoTheClientRetries() throws Exception {
        when(service.completeMultipartUpload(eq("file-1"), any()))
                .thenThrow(new EventPublishException("Call complete again"));

        mvc.perform(
                        post("/api/uploads/file-1/multipart/complete")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"parts\":[{\"partNumber\":1,\"eTag\":\"e\"}]}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_PUBLISH_FAILED"));
    }

    @Test
    void anUploadPastTheDailyLimitIs429WithAClearMessage() throws Exception {
        when(service.initiateUpload(any()))
                .thenThrow(
                        new UsageLimitException(
                                ErrorCode.UPLOAD_LIMIT_REACHED, "You have used all 100 uploads"));

        mvc.perform(
                        post("/api/uploads/initiate")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(START))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_REACHED"))
                .andExpect(jsonPath("$.detail").value("You have used all 100 uploads"));
    }

    @Test
    void tooManyUploadsAtOnceIs429WithRetryAfter() throws Exception {
        when(service.initiateUpload(any()))
                .thenThrow(
                        new TooManyRequestsException(
                                ErrorCode.TOO_MANY_UPLOADS,
                                "Please wait 41 seconds and try again.",
                                Duration.ofMillis(40_200)));

        mvc.perform(
                        post("/api/uploads/initiate")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(START))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "41"))
                .andExpect(jsonPath("$.code").value("TOO_MANY_UPLOADS"))
                .andExpect(jsonPath("$.detail").value("Please wait 41 seconds and try again."));
    }

    @Test
    void aRejectedFileIs422() throws Exception {
        when(service.completeUpload("file-1"))
                .thenThrow(new FileRejectedException("The virus scanner flagged this file"));

        mvc.perform(post("/api/uploads/file-1/complete"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FILE_REJECTED"));
    }

    @Test
    void usageShowsTodaysUploadsAndStorage() throws Exception {
        when(usageLimits.usage())
                .thenReturn(
                        new UploadUsageResponse(
                                3,
                                100,
                                2048,
                                1_073_741_824,
                                Instant.parse("2027-01-01T00:00:00Z"),
                                1_048_576_000));

        mvc.perform(get("/api/uploads/usage"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uploadsToday").value(3))
                .andExpect(jsonPath("$.uploadLimit").value(100))
                .andExpect(jsonPath("$.storageBytes").value(2048))
                .andExpect(jsonPath("$.maxFileSizeBytes").value(1_048_576_000));
    }

    private static FileMetadataResponse uploaded() {
        return FileMetadataResponse.builder()
                .fileId("file-1")
                .status(UploadStatus.UPLOADED)
                .build();
    }
}
