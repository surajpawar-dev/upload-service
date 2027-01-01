package com.suraj.groundly.upload.service.usage;

import com.suraj.groundly.upload.security.CurrentUser;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Who is uploading, and whether they may start another upload within their limits. */
@Component
public class UploadCaller {

    private final CurrentUser currentUser;
    private final UsageLimitService usageLimits;

    public UploadCaller(CurrentUser currentUser, UsageLimitService usageLimits) {
        this.currentUser = currentUser;
        this.usageLimits = usageLimits;
    }

    /** The signed-in person's id, or empty while sign-in is off. */
    public Optional<String> id() {
        return currentUser.id();
    }

    /** Refuses an upload that would take the owner past a usage limit. */
    public void checkCanUpload(String owner, long sizeBytes) {
        usageLimits.checkCanUpload(owner, sizeBytes);
    }
}
