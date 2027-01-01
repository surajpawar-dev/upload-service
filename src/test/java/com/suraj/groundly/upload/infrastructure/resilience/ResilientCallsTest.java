package com.suraj.groundly.upload.infrastructure.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.model.S3Exception;

class ResilientCallsTest {

    private final RemoteFailurePredicate predicate = new RemoteFailurePredicate();

    @Test
    void networkFailuresAreRetried() {
        AtomicInteger attempts = new AtomicInteger();

        String result =
                TestResilience.calls()
                        .call(
                                "s3",
                                () -> {
                                    if (attempts.incrementAndGet() == 1) {
                                        throw SdkClientException.create("reset");
                                    }
                                    return "ok";
                                });

        assertThat(result).isEqualTo("ok");
        assertThat(attempts).hasValue(2);
    }

    @Test
    void clientErrorsAreNotRetried() {
        AtomicInteger attempts = new AtomicInteger();
        S3Exception badRequest = (S3Exception) S3Exception.builder().statusCode(400).build();

        assertThatThrownBy(
                        () ->
                                TestResilience.calls()
                                        .run(
                                                "s3",
                                                () -> {
                                                    attempts.incrementAndGet();
                                                    throw badRequest;
                                                }))
                .isSameAs(badRequest);
        assertThat(attempts).hasValue(1);
    }

    @Test
    void anOpenBreakerFailsFast() {
        CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();
        breakers.circuitBreaker("sqs").transitionToOpenState();

        ResilientCalls calls = TestResilience.calls(breakers);
        Runnable noop = () -> {};

        assertThatThrownBy(() -> calls.run("sqs", noop))
                .isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void onlyNetworkFailuresAndServerErrorsCount() {
        assertThat(predicate.test(SdkClientException.create("timeout"))).isTrue();
        assertThat(predicate.test(S3Exception.builder().statusCode(503).build())).isTrue();
        assertThat(predicate.test(S3Exception.builder().statusCode(404).build())).isFalse();
        assertThat(predicate.test(new IllegalStateException())).isFalse();
    }
}
