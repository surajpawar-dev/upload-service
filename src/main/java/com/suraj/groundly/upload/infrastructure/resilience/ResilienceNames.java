package com.suraj.groundly.upload.infrastructure.resilience;

/** Names of the retry and circuit breaker settings in application.properties. */
public final class ResilienceNames {

    public static final String S3 = "s3";
    public static final String SQS = "sqs";
    public static final String PROCESSING_API = "processing-api";

    private ResilienceNames() {}
}
