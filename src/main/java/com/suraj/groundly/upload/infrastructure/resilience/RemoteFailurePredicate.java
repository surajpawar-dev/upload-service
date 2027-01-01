package com.suraj.groundly.upload.infrastructure.resilience;

import java.util.function.Predicate;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Counts only failures that a retry can fix: the network, a timeout, or a 5xx from AWS. A 4xx such
 * as a missing key or bad part list is the caller's problem and is not retried.
 */
public class RemoteFailurePredicate implements Predicate<Throwable> {

    private static final int FIRST_SERVER_ERROR = 500;

    @Override
    public boolean test(Throwable failure) {
        if (failure instanceof SdkClientException) {
            return true;
        }
        return failure instanceof AwsServiceException service
                && service.statusCode() >= FIRST_SERVER_ERROR;
    }
}
