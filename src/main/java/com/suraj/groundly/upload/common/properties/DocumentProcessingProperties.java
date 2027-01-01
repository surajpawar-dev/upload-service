package com.suraj.groundly.upload.common.properties;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** How the upload service tells the document processing service that a file is ready. */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.document-processing")
public class DocumentProcessingProperties {

    /** {@code sqs} (default), {@code http} or {@code logging} (no hand-off, for local testing). */
    @NotNull private Publisher publisher = Publisher.SQS;

    /** Queue that the processing service polls. Required when publisher is {@code sqs}. */
    private String queueUrl;

    /** Base URL of the processing service. Used when publisher is {@code http}. */
    private String baseUrl = "http://localhost:8081";

    private String language = "en";

    public enum Publisher {
        SQS,
        HTTP,
        LOGGING
    }
}
