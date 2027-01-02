package com.suraj.groundly.upload.service.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.suraj.groundly.upload.client.document.DocumentUsageClient;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.common.properties.UsageLimitProperties;
import com.suraj.groundly.upload.dto.UploadUsageResponse;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.UsageLimitException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.opensearch.service.repo.InMemoryFileMetadataRepository;
import com.suraj.groundly.upload.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UsageLimitServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
    private static final String OWNER = "user-7";
    private static final long GIB = 1_073_741_824L;

    private final DocumentUsageClient documentUsage = mock(DocumentUsageClient.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private InMemoryFileMetadataRepository repository;

    @BeforeEach
    void setUp() {
        repository = new InMemoryFileMetadataRepository();
        when(currentUser.isLimited()).thenReturn(true);
        when(currentUser.id()).thenReturn(Optional.of(OWNER));
        when(currentUser.personToken()).thenReturn(Optional.of("token"));
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.of(0));
    }

    @Test
    void uploadsWithinTheLimitsGoAhead() {
        upload(OWNER, NOW.minusSeconds(60));

        assertThatCode(() -> service(2, GIB).checkCanUpload(OWNER, 100)).doesNotThrowAnyException();
    }

    @Test
    void theDailyLimitCountsOnlyTodaysUploads() {
        upload(OWNER, Instant.parse("2026-12-30T23:59:00Z"));
        upload(OWNER, Instant.parse("2026-12-31T00:00:00Z"));
        upload(OWNER, NOW);
        upload("someone-else", NOW);

        assertThatThrownBy(() -> service(2, GIB).checkCanUpload(OWNER, 100))
                .isInstanceOf(UsageLimitException.class)
                .hasMessageContaining("all 2 uploads for today")
                .satisfies(
                        error ->
                                assertThat(((UsageLimitException) error).errorCode())
                                        .isEqualTo(ErrorCode.UPLOAD_LIMIT_REACHED));
    }

    @Test
    void aFileThatWouldPassTheStorageLimitIsRefused() {
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.of(GIB - 10));

        assertThatThrownBy(() -> service(100, GIB).checkCanUpload(OWNER, 11))
                .isInstanceOf(UsageLimitException.class)
                .hasMessageContaining("1 GB storage limit")
                .hasMessageContaining("1024.0 MB used")
                .hasMessageContaining("Delete documents");
    }

    @Test
    void aFileThatJustFitsGoesAhead() {
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.of(GIB - 10));

        assertThatCode(() -> service(100, GIB).checkCanUpload(OWNER, 10))
                .doesNotThrowAnyException();
    }

    @Test
    void storageIsNotCheckedWhenProcessingCannotSay() {
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.empty());

        assertThatCode(() -> service(100, 10).checkCanUpload(OWNER, 5)).doesNotThrowAnyException();
    }

    @Test
    void zeroTurnsALimitOff() {
        upload(OWNER, NOW);
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.of(10 * GIB));

        assertThatCode(() -> service(0, 0).checkCanUpload(OWNER, GIB)).doesNotThrowAnyException();
    }

    @Test
    void adminsAndServicesAreNotLimited() {
        when(currentUser.isLimited()).thenReturn(false);
        upload(OWNER, NOW);

        assertThatCode(() -> service(1, 1).checkCanUpload(OWNER, GIB)).doesNotThrowAnyException();
        verifyNoInteractions(documentUsage);
    }

    @Test
    void usageShowsWhereTheCallerStands() {
        upload(OWNER, NOW);
        when(documentUsage.storageBytes("token")).thenReturn(OptionalLong.of(2048));

        UploadUsageResponse usage = service(100, GIB).usage();

        assertThat(usage.uploadsToday()).isEqualTo(1);
        assertThat(usage.uploadLimit()).isEqualTo(100);
        assertThat(usage.storageBytes()).isEqualTo(2048);
        assertThat(usage.storageLimitBytes()).isEqualTo(GIB);
        assertThat(usage.resetsAt()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void theDayFollowsTheConfiguredTimeZone() {
        ZoneId india = ZoneId.of("Asia/Kolkata");
        UsageLimitService service =
                new UsageLimitService(
                        repository,
                        documentUsage,
                        currentUser,
                        new UsageLimitProperties(100, GIB, india),
                        new UploadProperties(),
                        Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.usage().resetsAt()).isEqualTo(Instant.parse("2026-12-31T18:30:00Z"));
    }

    @Test
    void callersWithoutLimitsSeeNoLimits() {
        when(currentUser.isLimited()).thenReturn(false);
        when(currentUser.id()).thenReturn(Optional.empty());
        when(currentUser.personToken()).thenReturn(Optional.empty());

        UploadUsageResponse usage = service(100, GIB).usage();

        assertThat(usage.uploadsToday()).isZero();
        assertThat(usage.uploadLimit()).isZero();
        assertThat(usage.storageLimitBytes()).isZero();
    }

    @Test
    void sizesReadAsPeopleWriteThem() {
        assertThat(UsageLimitService.readable(512)).isEqualTo("512 bytes");
        assertThat(UsageLimitService.readable(1536)).isEqualTo("1.5 KB");
        assertThat(UsageLimitService.readable(GIB)).isEqualTo("1 GB");
    }

    private UsageLimitService service(int uploadsPerDay, long storageBytes) {
        return new UsageLimitService(
                repository,
                documentUsage,
                currentUser,
                new UsageLimitProperties(uploadsPerDay, storageBytes, ZoneOffset.UTC),
                new UploadProperties(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void upload(String owner, Instant at) {
        repository.save(
                FileDocument.builder()
                        .fileId(UUID.randomUUID().toString())
                        .uploadedBy(owner)
                        .createdAt(at)
                        .idempotencyKey(UUID.randomUUID().toString())
                        .build());
    }
}
