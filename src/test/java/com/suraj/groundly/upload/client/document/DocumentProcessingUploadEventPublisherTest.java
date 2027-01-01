package com.suraj.groundly.upload.client.document;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import com.suraj.groundly.upload.common.properties.S3Properties;
import com.suraj.groundly.upload.exception.EventPublishException;
import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;
import com.suraj.groundly.upload.infrastructure.resilience.TestResilience;
import com.suraj.groundly.upload.infrastructure.security.ServiceTokenProvider;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.client.MockServerRestTemplateCustomizer;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;

class DocumentProcessingUploadEventPublisherTest {

    private final ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
    private MockRestServiceServer server;
    private DocumentProcessingUploadEventPublisher publisher;

    @BeforeEach
    void setUp() {
        DocumentProcessingProperties properties = new DocumentProcessingProperties();
        properties.setBaseUrl("http://processing.test");
        S3Properties s3 = new S3Properties();
        s3.getS3().setBucketName("documents");
        MockServerRestTemplateCustomizer customizer = new MockServerRestTemplateCustomizer();
        when(tokens.token()).thenReturn(Optional.of("service-token"));
        publisher =
                new DocumentProcessingUploadEventPublisher(
                        new RestTemplateBuilder(customizer),
                        properties,
                        s3,
                        tokens,
                        TestResilience.calls());
        server = customizer.getServer();
    }

    @Test
    void theFileIsSentWithTheServiceTokenAndOwner() {
        server.expect(requestTo("/documents/process"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer service-token"))
                .andExpect(jsonPath("$.documentId").value("file-1"))
                .andExpect(jsonPath("$.ownerId").value("user-1"))
                .andExpect(jsonPath("$.sizeBytes").value(10))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        publisher.publishUploadCompleted(SqsUploadEventPublisherTest.document());

        server.verify();
    }

    @Test
    void aProcessingServiceThatKeepsFailingIsReported() {
        server.expect(ExpectedCount.times(2), requestTo("/documents/process"))
                .andRespond(withServerError());
        FileDocument document = SqsUploadEventPublisherTest.document();

        assertThatThrownBy(() -> publisher.publishUploadCompleted(document))
                .isInstanceOf(EventPublishException.class);
        server.verify();
    }
}
