package com.suraj.groundly.upload.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Runs a call to another system behind its named circuit breaker, retrying the failures that the
 * named retry settings allow. An open breaker fails fast with {@code CallNotPermittedException}.
 */
@Component
public class ResilientCalls {

    private final RetryRegistry retries;
    private final CircuitBreakerRegistry breakers;

    public ResilientCalls(RetryRegistry retries, CircuitBreakerRegistry breakers) {
        this.retries = retries;
        this.breakers = breakers;
    }

    public <T> T call(String name, Supplier<T> call) {
        Supplier<T> guarded = CircuitBreaker.decorateSupplier(breakers.circuitBreaker(name), call);
        return Retry.decorateSupplier(retries.retry(name), guarded).get();
    }

    public void run(String name, Runnable call) {
        call(
                name,
                () -> {
                    call.run();
                    return null;
                });
    }
}
