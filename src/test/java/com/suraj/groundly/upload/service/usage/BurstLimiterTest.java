package com.suraj.groundly.upload.service.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.suraj.groundly.upload.common.properties.BurstLimitProperties;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.TooManyRequestsException;
import com.suraj.groundly.upload.security.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BurstLimiterTest {

    private static final Instant START = Instant.parse("2027-01-02T10:00:00Z");

    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final MutableClock clock = new MutableClock(START);

    @BeforeEach
    void setUp() {
        when(currentUser.isLimited()).thenReturn(true);
    }

    @Test
    void uploadsPastTheLimitWaitForTheWindowToEnd() {
        BurstLimiter limiter = limiter(3, 2, 100);
        limiter.acquireUpload("asha");
        limiter.acquireUpload("asha");
        limiter.acquireUpload("asha");
        clock.advance(Duration.ofSeconds(20));

        assertThatThrownBy(() -> limiter.acquireUpload("asha"))
                .isInstanceOfSatisfying(
                        TooManyRequestsException.class,
                        ex -> {
                            assertThat(ex.errorCode()).isEqualTo(ErrorCode.TOO_MANY_UPLOADS);
                            assertThat(ex.getRetryAfter()).isEqualTo(Duration.ofSeconds(40));
                            assertThat(ex.getMessage()).contains("40 seconds");
                        });

        clock.advance(Duration.ofSeconds(40));
        assertThatCode(() -> limiter.acquireUpload("asha")).doesNotThrowAnyException();
    }

    @Test
    void eachPersonAndEachKindIsCountedOnItsOwn() {
        BurstLimiter limiter = limiter(1, 1, 100);
        limiter.acquireUpload("asha");

        assertThatCode(() -> limiter.acquireUpload("ravi")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.acquireImport("asha")).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.acquireImport("asha"))
                .isInstanceOfSatisfying(
                        TooManyRequestsException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.TOO_MANY_IMPORTS));
    }

    @Test
    void zeroTurnsALimitOff() {
        BurstLimiter limiter = limiter(0, 0, 100);

        assertThatCode(
                        () -> {
                            for (int i = 0; i < 50; i++) {
                                limiter.acquireUpload("asha");
                                limiter.acquireImport("asha");
                            }
                        })
                .doesNotThrowAnyException();
        assertThat(limiter.trackedKeys()).isZero();
    }

    @Test
    void adminsAndServicesAreNotCounted() {
        when(currentUser.isLimited()).thenReturn(false);
        BurstLimiter limiter = limiter(1, 1, 100);

        limiter.acquireUpload("admin");
        assertThatCode(() -> limiter.acquireUpload("admin")).doesNotThrowAnyException();
        assertThat(limiter.trackedKeys()).isZero();
    }

    @Test
    void endedWindowsAreDroppedOnceManyPeopleAreCounted() {
        BurstLimiter limiter = limiter(5, 5, 3);
        limiter.acquireUpload("a");
        limiter.acquireUpload("b");
        limiter.acquireUpload("c");
        clock.advance(Duration.ofMinutes(2));

        limiter.acquireUpload("d");

        assertThat(limiter.trackedKeys()).isEqualTo(1);
    }

    private BurstLimiter limiter(int uploads, int imports, int maxTracked) {
        return new BurstLimiter(
                new BurstLimitProperties(uploads, imports, Duration.ofMinutes(1), maxTracked),
                currentUser,
                clock);
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
