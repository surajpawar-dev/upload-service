package com.suraj.groundly.upload.common.properties;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Short-term limits that stop one person from starting a flood of uploads or imports. A limit of 0
 * turns it off. Admins and other services have none.
 *
 * @param uploadsPerWindow uploads a person may start in one window
 * @param importsPerWindow link imports a person may start in one window
 * @param window how long one window lasts
 * @param maxTrackedPeople how many people are counted at once before ended windows are dropped
 */
@Validated
@ConfigurationProperties(prefix = "app.usage.burst")
public record BurstLimitProperties(
        @PositiveOrZero int uploadsPerWindow,
        @PositiveOrZero int importsPerWindow,
        @NotNull Duration window,
        @Positive int maxTrackedPeople) {}
