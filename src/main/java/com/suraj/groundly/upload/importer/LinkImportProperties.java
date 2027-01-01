package com.suraj.groundly.upload.importer;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** How files are fetched when someone imports a web page or a shared Google Drive file by link. */
@ConfigurationProperties(prefix = "upload.import")
@Getter
@Setter
@Validated
public class LinkImportProperties {

    private static final long DEFAULT_MAX_BYTES = 10L * 1024L * 1024L;
    private static final int DEFAULT_MAX_REDIRECTS = 5;

    /** Whether the import endpoint is on. */
    private boolean enabled = true;

    /**
     * The largest file a link may bring in. Imports are stored through the backend, so this is also
     * capped at the small-file limit.
     */
    @Positive private long maxBytes = DEFAULT_MAX_BYTES;

    private Duration connectTimeout = Duration.ofSeconds(10);

    private Duration readTimeout = Duration.ofSeconds(30);

    @Min(0) @Max(10) private int maxRedirects = DEFAULT_MAX_REDIRECTS;

    /**
     * Lets links reach private, loopback and link-local addresses. Leave this off outside local
     * development, or a link could be used to read internal services.
     */
    private boolean allowPrivateHosts;

    @NotBlank private String userAgent = "Groundly-Importer/1.0";
}
