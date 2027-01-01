package com.suraj.groundly.upload.client.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class DocumentUsageClientTest {

    private MockRestServiceServer server;
    private DocumentUsageClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://processing.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new DocumentUsageClient(builder);
    }

    @Test
    void storageIsAskedForWithThePersonsToken() {
        server.expect(requestTo("http://processing.test/documents/usage"))
                .andExpect(header("Authorization", "Bearer person-token"))
                .andRespond(
                        withSuccess(
                                "{\"documentCount\":2,\"storageBytes\":4096}",
                                MediaType.APPLICATION_JSON));

        assertThat(client.storageBytes("person-token")).hasValue(4096);
        server.verify();
    }

    @Test
    void anUnreachableProcessingServiceGivesNoAnswer() {
        server.expect(requestTo("http://processing.test/documents/usage"))
                .andRespond(withServerError());

        assertThat(client.storageBytes("person-token")).isEmpty();
    }

    @Test
    void theProductionClientUsesTheConfiguredAddress() {
        DocumentProcessingProperties properties = new DocumentProcessingProperties();
        properties.setBaseUrl("http://127.0.0.1:1");

        assertThat(new DocumentUsageClient(properties).storageBytes("t")).isEmpty();
    }
}
