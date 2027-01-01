package com.suraj.groundly.upload.common.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * This service's own account on groundly-auth-service, used to get a token when it calls the
 * processing service over HTTP. Unused with the SQS hand-off.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "security.service-client")
public class ServiceClientProperties {

    private String tokenUri = "http://localhost:8084/oauth2/token";

    private String clientId = "upload-service";

    private String clientSecret;

    public boolean configured() {
        return clientSecret != null && !clientSecret.isBlank();
    }
}
