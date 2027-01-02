package com.suraj.groundly.upload.infrastructure.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.exception.InvalidUploadRequestException;
import com.suraj.groundly.upload.exception.UploadStateException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class LocalObjectStorageServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

    @TempDir Path folder;

    private LocalObjectStorageService storage() {
        return new LocalObjectStorageService(
                folder, new UploadProperties(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void filesAreSavedUnderTheFolder() {
        LocalObjectStorageService storage = storage();
        String key = storage.buildObjectKey("file-1", "Notes.pdf");

        storage.uploadThroughBackend(
                key, "application/pdf", new MockMultipartFile("file", new byte[] {1}));

        assertThat(Files.isRegularFile(folder.resolve("file-1/notes.pdf"))).isTrue();
        assertThat(storage.objectExists(key)).isTrue();
        assertThat(storage.objectExists("file-2/other.pdf")).isFalse();
    }

    @Test
    void linksPointAtLocalFiles() {
        LocalObjectStorageService storage = storage();

        assertThat(storage.presignPutObject("file-1/a.pdf", "application/pdf", 10).getProtocol())
                .isEqualTo("file");
        assertThat(storage.presignUploadPart("file-1/a.pdf", "up", 2, 10).toString())
                .endsWith("a.pdf.part-2");
        assertThat(storage.initiateMultipartUpload("file-1/a.pdf", "application/pdf"))
                .isEqualTo("local-" + NOW.toEpochMilli());
        assertThat(storage.presignedUrlExpiresAt()).isAfter(NOW);
    }

    @Test
    void keysCannotLeaveTheFolder() {
        LocalObjectStorageService storage = storage();

        assertThatThrownBy(() -> storage.objectExists("../outside.pdf"))
                .isInstanceOf(InvalidUploadRequestException.class);
    }

    @Test
    void multipartNeedsS3() {
        LocalObjectStorageService storage = storage();
        List<com.suraj.groundly.upload.dto.CompletedPartRequest> parts = List.of();

        assertThatThrownBy(() -> storage.completeMultipartUpload("k", "u", parts))
                .isInstanceOf(UploadStateException.class);
    }
}
