package com.suraj.groundly.upload.client.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.resilience.TestResilience;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

class SqsUploadEventPublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

    private final SqsClient sqs = mock(SqsClient.class);
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final DocumentProcessingProperties properties = new DocumentProcessingProperties();

    @Test
    void theEventNamesTheFileItsLocationAndItsOwner() throws Exception {
        properties.setQueueUrl("http://sqs.test/document-uploaded");

        publisher().publishUploadCompleted(document());

        SendMessageRequest sent = sentMessage();
        JsonNode body = mapper.readTree(sent.messageBody());
        assertThat(body.get("documentId").asText()).isEqualTo("file-1");
        assertThat(body.get("s3Bucket").asText()).isEqualTo("documents");
        assertThat(body.get("ownerId").asText()).isEqualTo("user-1");
        assertThat(body.get("title").asText()).isEqualTo("Meeting notes");
        assertThat(sent.messageGroupId()).isNull();
    }

    @Test
    void fifoQueuesGetAGroupAndDeduplicationId() {
        properties.setQueueUrl("http://sqs.test/document-uploaded.fifo");

        publisher().publishUploadCompleted(document());

        SendMessageRequest sent = sentMessage();
        assertThat(sent.messageGroupId()).isEqualTo("file-1");
        assertThat(sent.messageDeduplicationId()).isEqualTo("file-1");
    }

    @Test
    void aMissingQueueUrlIsAConfigurationError() {
        SqsUploadEventPublisher publisher = publisher();
        FileDocument document = document();

        assertThatThrownBy(() -> publisher.publishUploadCompleted(document))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aQueueThatStaysDownIsReportedSoTheClientCanRetry() {
        properties.setQueueUrl("http://sqs.test/document-uploaded");
        when(sqs.sendMessage(any(SendMessageRequest.class)))
                .thenThrow(SdkClientException.create("reset"));
        SqsUploadEventPublisher publisher = publisher();
        FileDocument document = document();

        assertThatThrownBy(() -> publisher.publishUploadCompleted(document))
                .isInstanceOf(EventPublishException.class);
        verify(sqs, times(2)).sendMessage(any(SendMessageRequest.class));
    }

    private SqsUploadEventPublisher publisher() {
        S3Properties s3 = new S3Properties();
        s3.getS3().setBucketName("documents");
        return new SqsUploadEventPublisher(
                sqs,
                mapper,
                properties,
                s3,
                TestResilience.calls(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private SendMessageRequest sentMessage() {
        ArgumentCaptor<SendMessageRequest> request =
                ArgumentCaptor.forClass(SendMessageRequest.class);
        verify(sqs).sendMessage(request.capture());
        return request.getValue();
    }

    static FileDocument document() {
        return FileDocument.builder()
                .fileId("file-1")
                .fileName("notes.pdf")
                .title("Meeting notes")
                .contentType("application/pdf")
                .size(10L)
                .s3Key("file-1/notes.pdf")
                .checksum("abc")
                .uploadedBy("user-1")
                .build();
    }
}
