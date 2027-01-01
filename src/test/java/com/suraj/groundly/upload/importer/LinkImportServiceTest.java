package com.suraj.groundly.upload.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import com.suraj.groundly.upload.dto.InitiateUploadRequest;
import com.suraj.groundly.upload.dto.InitiateUploadResponse;
import com.suraj.groundly.upload.service.FileUploadService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.multipart.MultipartFile;

class LinkImportServiceTest {

    private final LinkImportProperties properties = new LinkImportProperties();
    private final UploadProperties uploadProperties = new UploadProperties();
    private final RemoteFileFetcher fetcher = mock(RemoteFileFetcher.class);
    private final FileUploadService uploads = mock(FileUploadService.class);
    private final LinkImportService service =
            new LinkImportService(
                    properties,
                    uploadProperties,
                    new LinkResolver(),
                    fetcher,
                    new ImportedFileNamer(),
                    uploads);

    @Test
    void importsAPageThroughTheNormalUploadSteps() throws Exception {
        byte[] page =
                "<html><title>Leave policy</title><body>Twenty days</body></html>"
                        .getBytes(StandardCharsets.UTF_8);
        when(fetcher.fetch(eq(URI.create("https://hr.example.com/leave")), anyLong()))
                .thenReturn(
                        new FetchedFile(
                                page,
                                "text/html",
                                null,
                                URI.create("https://hr.example.com/leave")));
        when(uploads.initiateUpload(any()))
                .thenReturn(InitiateUploadResponse.builder().fileId("f-1").build());
        FileMetadataResponse done = FileMetadataResponse.builder().fileId("f-1").build();
        when(uploads.uploadThroughBackend(eq("f-1"), any())).thenReturn(done);

        assertThat(
                        service.importLink(
                                new LinkImportRequest(
                                        "https://hr.example.com/leave", null, "user-1")))
                .isSameAs(done);

        ArgumentCaptor<InitiateUploadRequest> start =
                ArgumentCaptor.forClass(InitiateUploadRequest.class);
        verify(uploads).initiateUpload(start.capture());
        assertThat(start.getValue().getFileName()).isEqualTo("Leave policy.html");
        assertThat(start.getValue().getTitle()).isEqualTo("Leave policy");
        assertThat(start.getValue().getSize()).isEqualTo(page.length);
        assertThat(start.getValue().getChecksum()).hasSize(64);
        assertThat(start.getValue().getUploadedBy()).isEqualTo("user-1");
        ArgumentCaptor<MultipartFile> sent = ArgumentCaptor.forClass(MultipartFile.class);
        verify(uploads).uploadThroughBackend(eq("f-1"), sent.capture());
        assertThat(sent.getValue().getBytes()).isEqualTo(page);
        assertThat(sent.getValue().getContentType()).isEqualTo("text/html");
    }

    @Test
    void neverFetchesMoreThanTheSmallFileLimit() {
        properties.setMaxBytes(50L * 1024 * 1024);
        uploadProperties.setSmallFileMaxBytes(2048);
        when(fetcher.fetch(any(), eq(2048L))).thenThrow(LinkImportException.failed("too big"));
        assertThatThrownBy(
                        () ->
                                service.importLink(
                                        new LinkImportRequest(
                                                "https://example.com/a.pdf", null, null)))
                .hasMessage("too big");
    }

    @Test
    void refusesWhenTurnedOff() {
        properties.setEnabled(false);
        assertThatThrownBy(
                        () ->
                                service.importLink(
                                        new LinkImportRequest(
                                                "https://example.com/a.pdf", null, null)))
                .hasMessageContaining("turned off");
        verifyNoInteractions(fetcher, uploads);
    }
}
