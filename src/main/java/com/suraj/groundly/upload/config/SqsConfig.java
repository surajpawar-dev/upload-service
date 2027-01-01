package com.suraj.groundly.upload.config;

import com.suraj.groundly.upload.common.properties.S3Properties;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

@Configuration
@ConditionalOnProperty(
        prefix = "app.document-processing",
        name = "publisher",
        havingValue = "sqs",
        matchIfMissing = true)
public class SqsConfig {

    @Bean
    public SqsClient sqsClient(S3Properties properties) {
        var builder =
                SqsClient.builder()
                        .region(Region.of(properties.getRegion()))
                        .credentialsProvider(DefaultCredentialsProvider.builder().build());
        String endpoint = properties.getSqs().getEndpoint();
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }
}
