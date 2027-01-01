package com.suraj.groundly.upload.dto;

import com.suraj.groundly.upload.common.enums.UploadStatus;
import com.suraj.groundly.upload.common.enums.UploadStrategy;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Builder;
import lombok.Getter;

@Schema(description = "Upload initiation result")
@Builder
@Getter
public class InitiateUploadResponse {

    @Schema(description = "Generated file id")
    private String fileId;

    @Schema(description = "Business book id associated with this document")
    private String bookId;

    @Schema(description = "Document title")
    private String title;

    @Schema(description = "Private S3 object key")
    private String s3Key;

    @Schema(description = "SHA-256 checksum when supplied by the client")
    private String checksum;

    @Schema(description = "Current upload status")
    private UploadStatus status;

    @Schema(description = "Selected upload strategy")
    private UploadStrategy strategy;

    @Schema(description = "Presigned PUT URL for direct S3 upload")
    private String uploadUrl;

    @Schema(description = "S3 multipart upload id")
    private String uploadId;

    @Schema(description = "Presigned URLs for multipart upload parts")
    private List<PartUploadUrlResponse> partUploadUrls;
}
