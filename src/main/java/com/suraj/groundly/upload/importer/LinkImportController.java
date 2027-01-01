package com.suraj.groundly.upload.importer;

import com.suraj.groundly.upload.common.constants.ApplicationConstants.Routes;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(Routes.UPLOADS)
@Tag(name = "Document Uploads")
public class LinkImportController {

    private final LinkImportService service;

    public LinkImportController(LinkImportService service) {
        this.service = service;
    }

    @PostMapping(Routes.IMPORT)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Import a document from a link",
            description =
                    "Downloads a web page, a file on the web, or a Google Drive, Docs or Slides file"
                            + " shared with anyone who has the link, and sends it for processing.")
    @ApiResponse(responseCode = "201", description = "Imported and sent for processing")
    @ApiResponse(responseCode = "400", description = "The link can't be used", content = @Content)
    @ApiResponse(
            responseCode = "422",
            description = "The link could not be downloaded or is not a supported file",
            content = @Content)
    public FileMetadataResponse importLink(@Valid @RequestBody LinkImportRequest request) {
        return service.importLink(request);
    }
}
