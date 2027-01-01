package com.suraj.groundly.upload.client.document;

import com.suraj.groundly.upload.common.constants.ApplicationConstants.ErrorMessage;
import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.resilience.ResilienceNames;
import com.suraj.groundly.upload.infrastructure.resilience.ResilientCalls;
import com.suraj.groundly.upload.infrastructure.security.ServiceTokenProvider;
import com.suraj.groundly.upload.service.UploadEventPublisher;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
@ConditionalOnProperty(prefix = "app.document-processing", name = "publisher", havingValue = "http")
/** Calls the processing service's REST API directly. Use when SQS is not available. */
public class DocumentProcessingUploadEventPublisher implements UploadEventPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(DocumentProcessingUploadEventPublisher.class);

    private static final String PROCESS_DOCUMENT = "/documents/process";
    private static final String BEARER_PREFIX = "Bearer ";

    private final RestTemplate restTemplate;
    private final ResilientCalls resilientCalls;
    private final DocumentProcessingProperties properties;
    private final S3Properties s3Properties;

    public DocumentProcessingUploadEventPublisher(
            RestTemplateBuilder builder,
            DocumentProcessingProperties properties,
            S3Properties s3Properties,
            ServiceTokenProvider serviceTokenProvider,
            ResilientCalls resilientCalls) {
        this.resilientCalls = resilientCalls;
        this.restTemplate =
                builder.rootUri(properties.getBaseUrl())
                        .additionalInterceptors(
                                (request, body, execution) -> {
                                    serviceTokenProvider
                                            .token()
                                            .ifPresent(
                                                    token ->
                                                            request.getHeaders()
                                                                    .set(
                                                                            HttpHeaders
                                                                                    .AUTHORIZATION,
                                                                            BEARER_PREFIX + token));
                                    return execution.execute(request, body);
                                })
                        .build();
        this.properties = properties;
        this.s3Properties = s3Properties;
    }

    @Override
    public void publishUploadCompleted(FileDocument document) {
        ProcessDocumentRequest request =
                new ProcessDocumentRequest(
                        document.getFileName(),
                        s3Properties.getS3().getBucketName(),
                        document.getS3Key(),
                        document.getChecksum(),
                        properties.getLanguage(),
                        document.getFileId(),
                        document.getUploadedBy(),
                        document.getSize(),
                        document.getTitle());
        try {
            resilientCalls.run(
                    ResilienceNames.PROCESSING_API,
                    () -> restTemplate.postForObject(PROCESS_DOCUMENT, request, Object.class));
        } catch (RestClientException | CallNotPermittedException ex) {
            throw new EventPublishException(ErrorMessage.EVENT_PUBLISH_FAILED, ex);
        }
        log.info(
                "Submitted uploaded document to groundly-document-processing-service fileId={} s3Key={}",
                document.getFileId(),
                document.getS3Key());
    }
}
