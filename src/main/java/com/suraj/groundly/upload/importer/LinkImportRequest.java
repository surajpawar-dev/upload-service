package com.suraj.groundly.upload.importer;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A link to bring in as a document: a web page, a file on the web, or a shared Google file. */
@Schema(description = "Imports a document from a web link or a Google Drive share link")
public record LinkImportRequest(
        @Schema(
                        description = "An http or https link",
                        example = "https://drive.google.com/file/d/FILE_ID/view")
                @NotBlank @Size(max = 2048) String url,
        @Schema(description = "Title to show. Taken from the page or file name when left out.")
                @Size(max = 200) String title,
        @Schema(description = "Owner when sign-in is turned off. Ignored for signed-in callers.")
                @Size(max = 200) String uploadedBy) {}
