package com.suraj.groundly.upload.service.usage;

import com.suraj.groundly.upload.common.properties.BurstLimitProperties;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.exception.TooManyRequestsException;
import com.suraj.groundly.upload.security.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Counts each person's uploads and imports in fixed windows and refuses the ones past the limit.
 * The counts live in memory, so with several instances behind a load balancer each one counts on
 * its own. Admins, services and everyone while sign-in is off are not counted.
 */
@Slf4j
@Component
public class BurstLimiter {

    private static final String UPLOAD = "upload:";
    private static final String IMPORT = "import:";

    private final BurstLimitProperties properties;
    private final CurrentUser currentUser;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public BurstLimiter(BurstLimitProperties properties, CurrentUser currentUser, Clock clock) {
        this.properties = properties;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    /** Counts one upload for the owner, or refuses it with how long to wait. */
    public void acquireUpload(String owner) {
        acquire(
                UPLOAD + owner,
                properties.uploadsPerWindow(),
                ErrorCode.TOO_MANY_UPLOADS,
                "You started a lot of uploads in a short time.");
    }

    /** Counts one link import for the owner, or refuses it with how long to wait. */
    public void acquireImport(String owner) {
        acquire(
                IMPORT + owner,
                properties.importsPerWindow(),
                ErrorCode.TOO_MANY_IMPORTS,
                "You imported a lot of links in a short time.");
    }

    int trackedKeys() {
        return windows.size();
    }

    private void acquire(String key, int limit, ErrorCode code, String what) {
        if (limit <= 0 || !currentUser.isLimited()) {
            return;
        }
        Instant now = clock.instant();
        if (windows.size() >= properties.maxTrackedPeople()) {
            evictExpired(now);
        }
        Window window =
                windows.compute(
                        key,
                        (ignored, current) ->
                                current == null || current.expired(now)
                                        ? new Window(now.plus(properties.window()), 1)
                                        : current.increment());
        if (window.count() <= limit) {
            return;
        }
        Duration wait = Duration.between(now, window.resetsAt());
        long seconds = Math.max(1, wait.toSeconds() + (wait.toMillisPart() > 0 ? 1 : 0));
        log.info(
                "Refused: burst limit reached code={} limit={} waitSeconds={}",
                code,
                limit,
                seconds);
        throw new TooManyRequestsException(
                code, what + " Please wait " + seconds + " seconds and try again.", wait);
    }

    /** Drops ended windows once many people are counted, so memory stays bounded. */
    private void evictExpired(Instant now) {
        windows.values().removeIf(window -> window.expired(now));
    }

    private record Window(Instant resetsAt, int count) {

        boolean expired(Instant now) {
            return !now.isBefore(resetsAt);
        }

        Window increment() {
            return new Window(resetsAt, count + 1);
        }
    }
}
