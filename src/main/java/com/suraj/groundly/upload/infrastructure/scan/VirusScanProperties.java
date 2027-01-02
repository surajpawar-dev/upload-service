package com.suraj.groundly.upload.infrastructure.scan;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Where the ClamAV daemon runs and how long to wait for it. */
@ConfigurationProperties(prefix = VirusScanProperties.PREFIX)
@Getter
@Setter
@Validated
public class VirusScanProperties {

    public static final String PREFIX = "app.virus-scan";

    /** Scan every file before it is kept. Off by default so the service runs without ClamAV. */
    private boolean enabled;

    private String host = "localhost";

    @Min(1) @Max(65535) private int port = 3310;

    @NotNull private Duration connectTimeout = Duration.ofSeconds(5);

    /** How long to wait for the verdict once the file is sent; a large file takes a while. */
    @NotNull private Duration readTimeout = Duration.ofMinutes(2);

    /** Size of each piece sent to ClamAV. */
    @Min(1024) private int chunkBytes = 64 * 1024;
}
