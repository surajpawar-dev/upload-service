package com.suraj.groundly.upload.common.properties;

import com.suraj.groundly.upload.common.constants.ApplicationConstants;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = ApplicationConstants.Property.AWS_PREFIX)
@Getter
@Setter
@Validated
public class S3Properties {

    private String region = ApplicationConstants.Aws.REGION_DEFAULT;

    private S3 s3 = new S3();

    @Getter
    @Setter
    public static class S3 {

        private String bucketName;

        private String endpoint;

        private boolean pathStyleAccessEnabled;

        /**
         * Endpoint used in presigned URLs, when browsers must reach S3 at a different address than
         * the service does (for example {@code http://localhost:4566} for LocalStack in Docker).
         * Falls back to {@code endpoint}.
         */
        private String publicEndpoint;
    }

    private Sqs sqs = new Sqs();

    @Getter
    @Setter
    public static class Sqs {

        /** Endpoint override, for LocalStack. Leave empty for AWS. */
        private String endpoint;
    }
}
