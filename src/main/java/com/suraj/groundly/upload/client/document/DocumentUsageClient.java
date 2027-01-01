package com.suraj.groundly.upload.client.document;

import com.suraj.groundly.upload.common.properties.DocumentProcessingProperties;
import java.time.Duration;
import java.util.OptionalLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks the processing service how much storage a person's documents take. It knows when a document
 * is deleted, so its total is the one that counts. The person's own token is sent so the answer is
 * about them.
 */
@Slf4j
@Component
public class DocumentUsageClient {

    static final String USAGE_PATH = "/documents/usage";
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final RestClient restClient;

    @Autowired
    public DocumentUsageClient(DocumentProcessingProperties properties) {
        this(RestClient.builder().requestFactory(timeouts()).baseUrl(properties.getBaseUrl()));
    }

    DocumentUsageClient(RestClient.Builder builder) {
        this.restClient = builder.build();
    }

    /** The bytes the person's documents take, or empty when the processing service can't say. */
    public OptionalLong storageBytes(String personToken) {
        try {
            DocumentUsage usage =
                    restClient
                            .get()
                            .uri(USAGE_PATH)
                            .headers(headers -> headers.setBearerAuth(personToken))
                            .retrieve()
                            .body(DocumentUsage.class);
            return usage == null ? OptionalLong.empty() : OptionalLong.of(usage.storageBytes());
        } catch (RestClientException exception) {
            log.warn("Could not read storage use: {}", exception.getMessage());
            return OptionalLong.empty();
        }
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT);
        factory.setReadTimeout(TIMEOUT);
        return factory;
    }

    record DocumentUsage(long documentCount, long storageBytes) {}
}
