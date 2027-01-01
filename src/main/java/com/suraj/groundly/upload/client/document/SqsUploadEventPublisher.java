package com.suraj.groundly.upload.client.document;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.suraj.groundly.upload.common.constants.ApplicationConstants.ErrorMessage;
import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.resilience.ResilienceNames;
import com.suraj.groundly.upload.infrastructure.resilience.ResilientCalls;
import com.suraj.groundly.upload.service.UploadEventPublisher;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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

    private static final String FIFO_SUFFIX = ".fifo";

    private final SqsClient sqsClient;
    private final ObjectMapper objectMapper;
    private final DocumentProcessingProperties properties;
    private final S3Properties s3Properties;
    private final ResilientCalls resilientCalls;
    private final Clock clock;

    public SqsUploadEventPublisher(
            SqsClient sqsClient,
            ObjectMapper objectMapper,
            DocumentProcessingProperties properties,
            S3Properties s3Properties,
            ResilientCalls resilientCalls,
            Clock clock) {
        this.sqsClient = sqsClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.s3Properties = s3Properties;
        this.resilientCalls = resilientCalls;
        this.clock = clock;
    }

    @Override
    public void publishUploadCompleted(FileDocument document) {
        String queueUrl = properties.getQueueUrl();
        if (queueUrl == null || queueUrl.isBlank()) {
            throw new IllegalStateException(ErrorMessage.QUEUE_URL_MISSING);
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
                        document.getUploadedBy(),
                        clock.instant(),
                        document.getTitle());
        var request = SendMessageRequest.builder().queueUrl(queueUrl).messageBody(toJson(event));
        if (queueUrl.endsWith(FIFO_SUFFIX)) {
            request.messageGroupId(document.getFileId())
                    .messageDeduplicationId(document.getFileId());
        }
        SendMessageRequest message = request.build();
        try {
            resilientCalls.run(ResilienceNames.SQS, () -> sqsClient.sendMessage(message));
        } catch (SdkException | CallNotPermittedException ex) {
            throw new EventPublishException(ErrorMessage.EVENT_PUBLISH_FAILED, ex);
        }
        log.info(
                "Published document-uploaded event fileId={} s3Key={}",
                document.getFileId(),
                document.getS3Key());
    }

    private String toJson(DocumentUploadedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ErrorMessage.EVENT_SERIALIZATION_FAILED, ex);
        }
    }
}
