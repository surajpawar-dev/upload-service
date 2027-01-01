package com.suraj.groundly.upload.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import java.time.Duration;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/** Fast retry and breaker settings for unit tests: two tries, no wait. */
public final class TestResilience {

    private TestResilience() {}

    public static ResilientCalls calls() {
        return calls(CircuitBreakerRegistry.of(CircuitBreakerConfig.ofDefaults()));
    }

    public static ResilientCalls calls(CircuitBreakerRegistry breakers) {
        RetryConfig retry =
                RetryConfig.custom()
                        .maxAttempts(2)
                        .waitDuration(Duration.ofMillis(1))
                        .retryOnException(
                                new RemoteFailurePredicate()
                                        .or(HttpServerErrorException.class::isInstance)
                                        .or(ResourceAccessException.class::isInstance))
                        .build();
        return new ResilientCalls(RetryRegistry.of(retry), breakers);
    }
}
