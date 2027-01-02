package com.suraj.groundly.upload.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.suraj.groundly.upload.common.enums.UploadStatus;
import com.suraj.groundly.upload.common.enums.UploadStrategy;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.CompleteMultipartUploadRequest;
import com.suraj.groundly.upload.dto.CompletedPartRequest;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import com.suraj.groundly.upload.dto.InitiateUploadRequest;
import com.suraj.groundly.upload.dto.InitiateUploadResponse;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.exception.FileRejectedException;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.ResourceNotFoundException;
import com.suraj.groundly.upload.exception.StorageException;
import com.suraj.groundly.upload.exception.UploadStateException;
import com.suraj.groundly.upload.exception.UsageLimitException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.opensearch.service.repo.InMemoryFileMetadataRepository;
import com.suraj.groundly.upload.infrastructure.scan.ScanVerdict;
import com.suraj.groundly.upload.infrastructure.scan.VirusScanner;
import com.suraj.groundly.upload.infrastructure.storage.ObjectStorageService;
import com.suraj.groundly.upload.security.CurrentUser;
import com.suraj.groundly.upload.service.usage.BurstLimiter;
import com.suraj.groundly.upload.service.usage.UploadCaller;
import com.suraj.groundly.upload.service.usage.UsageLimitService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

class FileUploadServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
    private static final String PDF = "application/pdf";
    private static final String DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String CHECKSUM = "abc123";
    private static final byte[] PDF_BYTES = "%PDF-1.7 body".getBytes(StandardCharsets.US_ASCII);
    private static final long SMALL = 100;
    private static final long DIRECT = 5_000;
    private static final long MULTIPART = 25_000;

    private final ObjectStorageService storage = mock(ObjectStorageService.class);
    private final UploadEventPublisher publisher = mock(UploadEventPublisher.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final UsageLimitService usageLimits = mock(UsageLimitService.class);
    private final VirusScanner scanner = mock(VirusScanner.class);
    private InMemoryFileMetadataRepository repository;
    private FileUploadService service;

    @BeforeEach
    void setUp() {
        UploadProperties properties = new UploadProperties();
        properties.setSmallFileMaxBytes(1_000);
        properties.setMultipartMinBytes(20_000);
        properties.setMultipartPartSizeBytes(10_000);
        properties.setMaxFileSizeBytes(100_000);
        repository = new InMemoryFileMetadataRepository();
        service =
                new FileUploadService(
                        new UploadStrategyEngine(properties),
                        storage,
                        repository,
                        publisher,
                        properties,
                        new UploadCaller(currentUser, usageLimits, mock(BurstLimiter.class)),
                        scanner,
                        Clock.fixed(NOW, ZoneOffset.UTC));
        when(currentUser.id()).thenReturn(Optional.empty());
        when(storage.buildObjectKey(any(), any()))
                .thenAnswer(call -> call.getArgument(0) + "/" + call.getArgument(1));
        when(storage.presignPutObject(any(), any(), anyLong())).thenReturn(url("put"));
        when(storage.presignUploadPart(any(), any(), anyInt(), anyLong())).thenReturn(url("part"));
        when(storage.initiateMultipartUpload(any(), any())).thenReturn("upload-1");
        when(scanner.scan(any())).thenReturn(ScanVerdict.CLEAN);
    }

    @Test
    void smallFilesGoThroughTheBackend() {
        InitiateUploadResponse response = service.initiateUpload(request(SMALL, "key-1"));

        assertThat(response.getStrategy()).isEqualTo(UploadStrategy.BACKEND);
        assertThat(response.getUploadUrl()).isNull();
        FileDocument saved = repository.findById(response.getFileId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(UploadStatus.PENDING);
        assertThat(saved.getUploadedBy()).isEqualTo("user-1");
        assertThat(saved.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void mediumFilesGetASignedPutLink() {
        InitiateUploadResponse response = service.initiateUpload(request(DIRECT, "key-2"));

        assertThat(response.getStrategy()).isEqualTo(UploadStrategy.DIRECT_S3);
        assertThat(response.getUploadUrl()).isEqualTo(url("put").toString());
    }

    @Test
    void largeFilesGetOneSignedLinkPerPart() {
        InitiateUploadResponse response = service.initiateUpload(request(MULTIPART, "key-3"));

        assertThat(response.getStrategy()).isEqualTo(UploadStrategy.MULTIPART);
        assertThat(response.getUploadId()).isEqualTo("upload-1");
        assertThat(response.getPartUploadUrls()).hasSize(3);
    }

    @Test
    void aRepeatedStartReturnsTheSameUploadWithoutANewMultipartUpload() {
        InitiateUploadResponse first = service.initiateUpload(request(MULTIPART, "key-4"));
        InitiateUploadResponse again = service.initiateUpload(request(MULTIPART, "key-4"));

        assertThat(again.getFileId()).isEqualTo(first.getFileId());
        verify(storage).initiateMultipartUpload(any(), any());
    }

    @Test
    void aRepeatedStartWithOtherDetailsIsAConflict() {
        service.initiateUpload(request(SMALL, "key-5"));
        InitiateUploadRequest changed = request(SMALL, "key-5");
        changed.setTitle("Another title");

        assertThatThrownBy(() -> service.initiateUpload(changed))
                .isInstanceOf(UploadStateException.class);
    }

    @Test
    void onlySupportedFilesWithinTheSizeLimitAreAccepted() {
        InitiateUploadRequest wrongType = request(SMALL, "key-6");
        wrongType.setContentType("text/plain");
        InitiateUploadRequest wrongName = request(SMALL, "key-7");
        wrongName.setFileName("notes.txt");
        InitiateUploadRequest tooBig = request(200_000, "key-8");

        assertThatThrownBy(() -> service.initiateUpload(wrongType))
                .isInstanceOf(InvalidUploadRequestException.class);
        assertThatThrownBy(() -> service.initiateUpload(wrongName))
                .isInstanceOf(InvalidUploadRequestException.class);
        assertThatThrownBy(() -> service.initiateUpload(tooBig))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void theSignedInUserOwnsTheUploadWhateverTheRequestSays() {
        when(currentUser.id()).thenReturn(Optional.of("token-user"));

        InitiateUploadResponse response = service.initiateUpload(request(SMALL, "key-9"));

        assertThat(repository.findById(response.getFileId()).orElseThrow().getUploadedBy())
                .isEqualTo("token-user");
    }

    @Test
    void anUploadPastALimitIsRefusedBeforeAnythingIsSaved() {
        when(currentUser.id()).thenReturn(Optional.of("busy-user"));
        doThrow(new UsageLimitException(ErrorCode.UPLOAD_LIMIT_REACHED, "used all uploads"))
                .when(usageLimits)
                .checkCanUpload("busy-user", SMALL);

        assertThatThrownBy(() -> service.initiateUpload(request(SMALL, "key-limit")))
                .isInstanceOf(UsageLimitException.class);
        assertThat(repository.findByIdempotencyKey("key-limit")).isEmpty();
        verifyNoInteractions(storage);
    }

    @Test
    void withoutSignInTheRequestMustNameTheOwner() {
        InitiateUploadRequest anonymous = request(SMALL, "key-10");
        anonymous.setUploadedBy(" ");

        assertThatThrownBy(() -> service.initiateUpload(anonymous))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void someoneElsesFileIsNotFound() {
        String fileId = service.initiateUpload(request(SMALL, "key-11")).getFileId();
        when(currentUser.id()).thenReturn(Optional.of("intruder"));

        assertThatThrownBy(() -> service.getMetadata(fileId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theOwnerCanReadTheirFile() {
        when(currentUser.id()).thenReturn(Optional.of("owner"));
        String fileId = service.initiateUpload(request(SMALL, "key-12")).getFileId();

        assertThat(service.getMetadata(fileId).getUploadedBy()).isEqualTo("owner");
    }

    @Test
    void backendUploadStoresTheFileAndHandsItToProcessing() {
        String fileId = service.initiateUpload(request(SMALL, "key-13")).getFileId();

        FileMetadataResponse response = service.uploadThroughBackend(fileId, pdf(PDF_BYTES));

        assertThat(response.getStatus()).isEqualTo(UploadStatus.UPLOADED);
        assertThat(response.getChecksum()).hasSize(64);
        verify(storage).uploadThroughBackend(any(), any(), any());
        verify(publisher).publishUploadCompleted(any());
    }

    @Test
    void anUploadedFileIsNotStoredTwice() {
        String fileId = service.initiateUpload(request(SMALL, "key-14")).getFileId();
        service.uploadThroughBackend(fileId, pdf(PDF_BYTES));

        service.uploadThroughBackend(fileId, pdf(PDF_BYTES));

        verify(storage).uploadThroughBackend(any(), any(), any());
    }

    @Test
    void backendUploadIsOnlyForSmallFiles() {
        String fileId = service.initiateUpload(request(DIRECT, "key-15")).getFileId();

        MockMultipartFile file = pdf(PDF_BYTES);

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, file))
                .isInstanceOf(UploadStateException.class);
    }

    @Test
    void aFileThatIsNotReallyAPdfIsRejected() {
        String fileId = service.initiateUpload(request(SMALL, "key-16")).getFileId();
        MockMultipartFile fake =
                new MockMultipartFile("file", "paper.pdf", PDF, "hello".getBytes());
        MockMultipartFile wrongName = new MockMultipartFile("file", "paper.txt", PDF, PDF_BYTES);
        MockMultipartFile noType = new MockMultipartFile("file", "paper.pdf", null, PDF_BYTES);

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, fake))
                .isInstanceOf(InvalidUploadRequestException.class);
        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, wrongName))
                .isInstanceOf(InvalidUploadRequestException.class);
        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, noType))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void wordTextMarkdownAndHtmlFilesCanBeUploaded() {
        String[][] files = {
            {"notes.docx", DOCX},
            {"notes.txt", "text/plain"},
            {"README.md", "text/markdown"},
            {"page.html", "text/html; charset=utf-8"}
        };
        for (int i = 0; i < files.length; i++) {
            InitiateUploadRequest request = request(SMALL, "type-" + i);
            request.setFileName(files[i][0]);
            request.setContentType(files[i][1]);

            assertThat(service.initiateUpload(request).getFileId()).isNotBlank();
        }
    }

    @Test
    void aMarkdownFileIsStoredThroughTheBackend() {
        String fileId = service.initiateUpload(request(SMALL, "key-md")).getFileId();
        MockMultipartFile markdown =
                new MockMultipartFile(
                        "file",
                        "README.md",
                        "text/markdown",
                        "# Title\n\nBody".getBytes(StandardCharsets.UTF_8));

        assertThat(service.uploadThroughBackend(fileId, markdown).getStatus())
                .isEqualTo(UploadStatus.UPLOADED);
    }

    @Test
    void aTextFileWithBinaryContentOrAWordFileThatIsNotAnArchiveIsRejected() {
        String fileId = service.initiateUpload(request(SMALL, "key-bin")).getFileId();
        MockMultipartFile binary =
                new MockMultipartFile("file", "notes.txt", "text/plain", new byte[] {'a', 0, 'b'});
        MockMultipartFile fakeWord =
                new MockMultipartFile("file", "notes.docx", DOCX, "hello".getBytes());

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, binary))
                .isInstanceOf(InvalidUploadRequestException.class);
        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, fakeWord))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void anUnreadableFileIsRejected() throws IOException {
        String fileId = service.initiateUpload(request(SMALL, "key-17")).getFileId();
        MultipartFile broken = mock(MultipartFile.class);
        when(broken.getContentType()).thenReturn(PDF);
        when(broken.getOriginalFilename()).thenReturn("paper.pdf");
        when(broken.getSize()).thenReturn(10L);
        when(broken.getInputStream()).thenThrow(new IOException("disk"));

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, broken))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void aStorageFailureMarksTheUploadFailed() {
        String fileId = service.initiateUpload(request(SMALL, "key-18")).getFileId();
        doThrow(new StorageException("down", null))
                .when(storage)
                .uploadThroughBackend(any(), any(), any());

        MockMultipartFile file = pdf(PDF_BYTES);

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, file))
                .isInstanceOf(StorageException.class);
        assertThat(repository.findById(fileId).orElseThrow().getStatus())
                .isEqualTo(UploadStatus.FAILED);
    }

    @Test
    void directUploadCompletesOnceTheObjectIsInStorage() {
        String fileId = service.initiateUpload(request(DIRECT, "key-19")).getFileId();
        when(storage.objectExists(any())).thenReturn(true);
        stored(DIRECT);

        assertThat(service.completeUpload(fileId).getStatus()).isEqualTo(UploadStatus.UPLOADED);
        assertThat(service.completeUpload(fileId).getStatus()).isEqualTo(UploadStatus.UPLOADED);
        verify(publisher).publishUploadCompleted(any());
    }

    @Test
    void directUploadFailsWhenTheObjectIsMissing() {
        String fileId = service.initiateUpload(request(DIRECT, "key-20")).getFileId();
        when(storage.objectExists(any())).thenReturn(false);

        assertThatThrownBy(() -> service.completeUpload(fileId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(repository.findById(fileId).orElseThrow().getStatus())
                .isEqualTo(UploadStatus.FAILED);
    }

    @Test
    void directUploadNeedsAChecksum() {
        InitiateUploadRequest noChecksum = request(DIRECT, "key-21");
        noChecksum.setChecksum(null);
        String fileId = service.initiateUpload(noChecksum).getFileId();
        when(storage.objectExists(any())).thenReturn(true);
        stored(DIRECT);

        assertThatThrownBy(() -> service.completeUpload(fileId))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void completeIsOnlyForDirectUploads() {
        String small = service.initiateUpload(request(SMALL, "key-22")).getFileId();
        String large = service.initiateUpload(request(MULTIPART, "key-23")).getFileId();

        assertThatThrownBy(() -> service.completeUpload(small))
                .isInstanceOf(UploadStateException.class);
        assertThatThrownBy(() -> service.completeUpload(large))
                .isInstanceOf(UploadStateException.class);
    }

    @Test
    void multipartUploadIsAssembledAndHandedOn() {
        String fileId = service.initiateUpload(request(MULTIPART, "key-24")).getFileId();
        when(storage.objectExists(any())).thenReturn(false, true);
        stored(MULTIPART);

        FileMetadataResponse response = service.completeMultipartUpload(fileId, parts());

        assertThat(response.getStatus()).isEqualTo(UploadStatus.UPLOADED);
        verify(storage).completeMultipartUpload(any(), any(), any());
    }

    @Test
    void aRetryAfterAFailedHandOffDoesNotAssembleThePartsAgain() {
        String fileId = service.initiateUpload(request(MULTIPART, "key-25")).getFileId();
        when(storage.objectExists(any())).thenReturn(false, true, true, true);
        stored(MULTIPART);
        doThrow(new EventPublishException("queue down"))
                .doNothing()
                .when(publisher)
                .publishUploadCompleted(any());

        CompleteMultipartUploadRequest parts = parts();

        assertThatThrownBy(() -> service.completeMultipartUpload(fileId, parts))
                .isInstanceOf(EventPublishException.class);
        assertThat(service.completeMultipartUpload(fileId, parts()).getStatus())
                .isEqualTo(UploadStatus.UPLOADED);
        verify(storage).completeMultipartUpload(any(), any(), any());
    }

    @Test
    void multipartCompleteIsOnlyForLargeFiles() {
        String fileId = service.initiateUpload(request(DIRECT, "key-26")).getFileId();

        CompleteMultipartUploadRequest parts = parts();

        assertThatThrownBy(() -> service.completeMultipartUpload(fileId, parts))
                .isInstanceOf(UploadStateException.class);
        verify(storage, never()).completeMultipartUpload(any(), any(), any());
    }

    @Test
    void anUnknownFileIsNotFound() {
        assertThatThrownBy(() -> service.getMetadata("missing"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aFinishedUploadIsReturnedFromStartWithoutNewLinks() {
        String fileId = service.initiateUpload(request(DIRECT, "key-27")).getFileId();
        when(storage.objectExists(any())).thenReturn(true);
        stored(DIRECT);
        service.completeUpload(fileId);

        InitiateUploadResponse again = service.initiateUpload(request(DIRECT, "key-27"));

        assertThat(again.getStatus()).isEqualTo(UploadStatus.UPLOADED);
        assertThat(again.getUploadUrl()).isNull();
    }

    @Test
    void anInfectedSmallFileIsNotKept() {
        String fileId = service.initiateUpload(request(SMALL, "key-40")).getFileId();
        when(scanner.scan(any())).thenReturn(ScanVerdict.infected("Eicar-Test-Signature"));
        MultipartFile file = pdf(PDF_BYTES);

        assertThatThrownBy(() -> service.uploadThroughBackend(fileId, file))
                .isInstanceOf(FileRejectedException.class);
        verify(storage, never()).uploadThroughBackend(any(), any(), any());
        assertThat(repository.findById(fileId).orElseThrow().getStatus())
                .isEqualTo(UploadStatus.FAILED);
    }

    @Test
    void aDirectUploadOfTheWrongKindIsRemoved() {
        String fileId = service.initiateUpload(request(DIRECT, "key-41")).getFileId();
        when(storage.objectExists(any())).thenReturn(true);
        when(storage.objectSize(anyString())).thenReturn(DIRECT);
        when(storage.readHead(anyString(), anyInt()))
                .thenReturn("MZ not a pdf".getBytes(StandardCharsets.US_ASCII));

        assertThatThrownBy(() -> service.completeUpload(fileId))
                .isInstanceOf(FileRejectedException.class);
        verify(storage).deleteObject(anyString());
        verifyNoInteractions(publisher);
        assertThat(repository.findById(fileId).orElseThrow().getStatus())
                .isEqualTo(UploadStatus.FAILED);
    }

    @Test
    void aDirectUploadOfADifferentSizeIsRemoved() {
        String fileId = service.initiateUpload(request(DIRECT, "key-42")).getFileId();
        when(storage.objectExists(any())).thenReturn(true);
        when(storage.objectSize(anyString())).thenReturn(DIRECT * 10);
        when(storage.readHead(anyString(), anyInt())).thenReturn(PDF_BYTES);

        assertThatThrownBy(() -> service.completeUpload(fileId))
                .isInstanceOf(FileRejectedException.class);
        verify(storage).deleteObject(anyString());
        verifyNoInteractions(scanner);
    }

    @Test
    void anInfectedMultipartUploadIsRemovedAndNotHandedOn() {
        String fileId = service.initiateUpload(request(MULTIPART, "key-43")).getFileId();
        when(storage.objectExists(any())).thenReturn(false, true);
        stored(MULTIPART);
        when(scanner.scan(any())).thenReturn(ScanVerdict.infected("Win.Test.EICAR_HDB-1"));

        CompleteMultipartUploadRequest parts = parts();

        assertThatThrownBy(() -> service.completeMultipartUpload(fileId, parts))
                .isInstanceOf(FileRejectedException.class);
        verify(storage).deleteObject(anyString());
        verifyNoInteractions(publisher);
        assertThat(repository.findById(fileId).orElseThrow().getStatus())
                .isEqualTo(UploadStatus.FAILED);
    }

    private void stored(long size) {
        when(storage.objectSize(anyString())).thenReturn(size);
        when(storage.readHead(anyString(), anyInt())).thenReturn(PDF_BYTES);
        when(storage.openObject(anyString()))
                .thenAnswer(call -> new ByteArrayInputStream(PDF_BYTES));
    }

    private static InitiateUploadRequest request(long size, String idempotencyKey) {
        InitiateUploadRequest request = new InitiateUploadRequest();
        request.setBookId("book-1");
        request.setTitle("Notes");
        request.setFileName("notes.pdf");
        request.setContentType(PDF);
        request.setSize(size);
        request.setUploadedBy("user-1");
        request.setIdempotencyKey(idempotencyKey);
        request.setChecksum(CHECKSUM);
        return request;
    }

    private static CompleteMultipartUploadRequest parts() {
        CompletedPartRequest part = new CompletedPartRequest();
        part.setPartNumber(1);
        part.setETag("etag-1");
        CompleteMultipartUploadRequest request = new CompleteMultipartUploadRequest();
        request.setParts(List.of(part));
        return request;
    }

    private static MockMultipartFile pdf(byte[] content) {
        return new MockMultipartFile("file", "notes.pdf", PDF, content);
    }

    private static URL url(String name) {
        try {
            return URI.create("https://s3.test/" + name).toURL();
        } catch (MalformedURLException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
