package com.suraj.groundly.upload.service.usage;

import com.suraj.groundly.upload.client.document.DocumentUsageClient;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.common.properties.UsageLimitProperties;
import com.suraj.groundly.upload.dto.UploadUsageResponse;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.UsageLimitException;
import com.suraj.groundly.upload.infrastructure.opensearch.service.repo.FileMetadataRepository;
import com.suraj.groundly.upload.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Keeps each person within their daily upload count and their storage. Admins and services are not
 * limited, and neither is anyone while a limit is set to 0.
 */
@Slf4j
@Service
public class UsageLimitService {

    private static final double KIB = 1024d;
    private static final String[] UNITS = {"bytes", "KB", "MB", "GB", "TB"};

    private final FileMetadataRepository fileMetadataRepository;
    private final DocumentUsageClient documentUsageClient;
    private final CurrentUser currentUser;
    private final UsageLimitProperties limits;
    private final UploadProperties uploadProperties;
    private final Clock clock;

    public UsageLimitService(
            FileMetadataRepository fileMetadataRepository,
            DocumentUsageClient documentUsageClient,
            CurrentUser currentUser,
            UsageLimitProperties limits,
            UploadProperties uploadProperties,
            Clock clock) {
        this.fileMetadataRepository = fileMetadataRepository;
        this.documentUsageClient = documentUsageClient;
        this.currentUser = currentUser;
        this.limits = limits;
        this.uploadProperties = uploadProperties;
        this.clock = clock;
    }

    /**
     * Where the caller stands today. Callers without limits (admins, services, everyone while
     * sign-in is off) see their limits as 0.
     */
    public UploadUsageResponse usage() {
        boolean limited = currentUser.isLimited();
        return new UploadUsageResponse(
                currentUser.id().map(this::uploadsToday).orElse(0L),
                limited ? limits.uploadsPerDay() : 0,
                storageBytes(),
                limited ? limits.storageBytes() : 0,
                resetsAt(),
                uploadProperties.getMaxFileSizeBytes());
    }

    /**
     * Refuses a new upload that would go past the owner's daily count or their storage.
     *
     * @throws UsageLimitException with a message the person can act on
     */
    public void checkCanUpload(String owner, long sizeBytes) {
        if (!currentUser.isLimited()) {
            return;
        }
        if (limits.uploadsPerDay() > 0 && uploadsToday(owner) >= limits.uploadsPerDay()) {
            log.info("Upload refused: daily limit reached limit={}", limits.uploadsPerDay());
            throw new UsageLimitException(
                    ErrorCode.UPLOAD_LIMIT_REACHED,
                    "You have used all "
                            + limits.uploadsPerDay()
                            + " uploads for today. You can upload again after midnight ("
                            + limits.timeZone().getId()
                            + ").");
        }
        if (limits.storageBytes() > 0) {
            long used = storageBytes();
            if (used + sizeBytes > limits.storageBytes()) {
                log.info("Upload refused: storage limit reached used={} size={}", used, sizeBytes);
                throw new UsageLimitException(
                        ErrorCode.STORAGE_LIMIT_REACHED,
                        "This file would take you past your "
                                + readable(limits.storageBytes())
                                + " storage limit ("
                                + readable(used)
                                + " used). Delete documents you no longer need to make room.");
            }
        }
    }

    private long uploadsToday(String owner) {
        Instant startOfDay =
                LocalDate.now(clock.withZone(limits.timeZone()))
                        .atStartOfDay(limits.timeZone())
                        .toInstant();
        return fileMetadataRepository.countByUploadedByAndCreatedAtGreaterThanEqual(
                owner, startOfDay);
    }

    private long storageBytes() {
        return currentUser.personToken().stream()
                .mapToLong(token -> documentUsageClient.storageBytes(token).orElse(0))
                .findFirst()
                .orElse(0);
    }

    private Instant resetsAt() {
        ZonedDateTime now = ZonedDateTime.now(clock.withZone(limits.timeZone()));
        return now.toLocalDate().plusDays(1).atStartOfDay(limits.timeZone()).toInstant();
    }

    /** A size as people read it, such as {@code 1 GB} or {@code 950.5 MB}. */
    static String readable(long bytes) {
        double value = bytes;
        int unit = 0;
        while (value >= KIB && unit < UNITS.length - 1) {
            value /= KIB;
            unit++;
        }
        return unit == 0 || value == Math.rint(value)
                ? String.format(Locale.ROOT, "%d %s", Math.round(value), UNITS[unit])
                : String.format(Locale.ROOT, "%.1f %s", value, UNITS[unit]);
    }
}
