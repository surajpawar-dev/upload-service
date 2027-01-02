package com.suraj.groundly.upload.service.usage;

import com.suraj.groundly.upload.security.CurrentUser;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Who is uploading, and whether they may start another upload within their limits. */
@Component
public class UploadCaller {

    private final CurrentUser currentUser;
    private final UsageLimitService usageLimits;
    private final BurstLimiter burstLimiter;

    public UploadCaller(
            CurrentUser currentUser, UsageLimitService usageLimits, BurstLimiter burstLimiter) {
        this.currentUser = currentUser;
        this.usageLimits = usageLimits;
        this.burstLimiter = burstLimiter;
    }

    /** The signed-in person's id, or empty while sign-in is off. */
    public Optional<String> id() {
        return currentUser.id();
    }

    /**
     * Refuses an upload that would take the owner past a usage limit, then counts it against their
     * short-term limit. Only uploads that pass the daily and storage limits are counted.
     */
    public void checkCanUpload(String owner, long sizeBytes) {
        usageLimits.checkCanUpload(owner, sizeBytes);
        burstLimiter.acquireUpload(owner);
    }

    /**
     * Refuses a link import before anything is downloaded: when the owner has no uploads left
     * today, or has imported too many links in a short time.
     */
    public void checkCanImport(String owner) {
        usageLimits.checkCanUpload(owner, 0);
        burstLimiter.acquireImport(owner);
    }
}
