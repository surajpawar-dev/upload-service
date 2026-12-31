package com.suraj.rag.upload.client.document;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suraj.rag.upload.common.properties.DocumentProcessingProperties;
import com.suraj.rag.upload.common.properties.S3Properties;
import com.suraj.rag.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.rag.upload.service.UploadEventPublisher;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** Publishes a document-uploaded message that the processing service consumes from SQS. */
@Component
@ConditionalOnProperty(
        prefix = "app.document-processing",
        name = "publisher",
        havingValue = "sqs",
        matchIfMissing = true)
public class SqsUploadEventPublisher implements UploadEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SqsUploadEventPublisher.class);

    private final SqsClient sqsClient;
    private final ObjectMapper objectMapper;
    private final DocumentProcessingProperties properties;
    private final S3Properties s3Properties;

    public SqsUploadEventPublisher(
            SqsClient sqsClient,
            ObjectMapper objectMapper,
            DocumentProcessingProperties properties,
            S3Properties s3Properties) {
        this.sqsClient = sqsClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.s3Properties = s3Properties;
    }

    @Override
    @Retryable(
            retryFor = SdkException.class,
            maxAttempts = 3,
            backoff = @Backoff(delay = 500, multiplier = 2.0))
    public void publishUploadCompleted(FileDocument document) {
        String queueUrl = properties.getQueueUrl();
        if (queueUrl == null || queueUrl.isBlank()) {
            throw new IllegalStateException(
                    "app.document-processing.queue-url must be set when the publisher is sqs");
        }
        var event =
                new DocumentUploadedEvent(
                        document.getFileId(),
                        document.getFileName(),
                        document.getContentType(),
                        document.getSize(),
                        s3Properties.getS3().getBucketName(),
                        document.getS3Key(),
                        document.getChecksum(),
                        properties.getLanguage(),
                        Instant.now());
        var request = SendMessageRequest.builder().queueUrl(queueUrl).messageBody(toJson(event));
        if (queueUrl.endsWith(".fifo")) {
            request.messageGroupId(document.getFileId())
                    .messageDeduplicationId(document.getFileId());
        }
        sqsClient.sendMessage(request.build());
        log.info(
                "Published document-uploaded event fileId={} s3Key={}",
                document.getFileId(),
                document.getS3Key());
    }

    private String toJson(DocumentUploadedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialise document-uploaded event", ex);
        }
    }
}
