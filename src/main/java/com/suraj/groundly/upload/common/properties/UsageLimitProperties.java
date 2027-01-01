package com.suraj.groundly.upload.common.properties;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How much one person may upload. A limit of 0 turns that limit off. Admins and other services have
 * no limits.
 *
 * @param uploadsPerDay files a person may start uploading each day
 * @param storageBytes total size of the files a person may keep
 * @param timeZone where a day starts and ends
 */
@Validated
@ConfigurationProperties(prefix = "app.usage")
public record UsageLimitProperties(
        @PositiveOrZero int uploadsPerDay,
        @PositiveOrZero long storageBytes,
        @NotNull ZoneId timeZone) {}
