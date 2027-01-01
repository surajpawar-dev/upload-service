package com.suraj.groundly.upload.controller;

import com.suraj.groundly.upload.common.constants.ApplicationConstants.Routes;
import com.suraj.groundly.upload.dto.CompleteMultipartUploadRequest;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import com.suraj.groundly.upload.dto.InitiateUploadRequest;
import com.suraj.groundly.upload.dto.InitiateUploadResponse;
import com.suraj.groundly.upload.dto.UploadUsageResponse;
import com.suraj.groundly.upload.service.FileUploadService;
import com.suraj.groundly.upload.service.usage.UsageLimitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@RequestMapping(Routes.UPLOADS)
@Tag(name = "Document Uploads", description = "Document upload lifecycle and metadata APIs")
public class FileUploadController {

    private final FileUploadService fileUploadService;
    private final UsageLimitService usageLimitService;

    @PostMapping(Routes.INITIATE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Initiate an upload",
            description =
                    "Creates metadata and returns the selected upload strategy with presigned URLs when needed.")
    @ApiResponse(responseCode = "201", description = "Upload initialized")
    @ApiResponse(responseCode = "400", description = "Invalid request", content = @Content)
    public InitiateUploadResponse initiateUpload(
            @Valid @RequestBody InitiateUploadRequest request) {
        return fileUploadService.initiateUpload(request);
    }

    @PostMapping(value = Routes.CONTENT, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a small file through the backend")
    @ApiResponse(responseCode = "200", description = "File uploaded")
    @ApiResponse(responseCode = "404", description = "File metadata not found", content = @Content)
    @ApiResponse(responseCode = "409", description = "Invalid upload strategy", content = @Content)
    public FileMetadataResponse uploadThroughBackend(
            @PathVariable @Schema(description = "File metadata id") String fileId,
            @RequestPart MultipartFile file) {
        return fileUploadService.uploadThroughBackend(fileId, file);
    }

    @PostMapping(Routes.COMPLETE)
    @Operation(summary = "Complete a direct S3 upload")
    public FileMetadataResponse completeUpload(@PathVariable String fileId) {
        return fileUploadService.completeUpload(fileId);
    }

    @PostMapping(Routes.COMPLETE_MULTIPART)
    @Operation(summary = "Complete a multipart upload")
    public FileMetadataResponse completeMultipartUpload(
            @PathVariable String fileId,
            @Valid @RequestBody CompleteMultipartUploadRequest request) {
        return fileUploadService.completeMultipartUpload(fileId, request);
    }

    @GetMapping(Routes.USAGE)
    @Operation(summary = "How much the caller has uploaded today and the storage they use")
    public UploadUsageResponse usage() {
        return usageLimitService.usage();
    }

    @GetMapping(Routes.FILE)
    @Operation(summary = "Get file metadata")
    public FileMetadataResponse getMetadata(@PathVariable String fileId) {
        return fileUploadService.getMetadata(fileId);
    }
}
