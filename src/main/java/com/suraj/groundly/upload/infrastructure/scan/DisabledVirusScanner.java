package com.suraj.groundly.upload.infrastructure.scan;

import java.io.InputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Used when scanning is off: every file passes without being read. */
@Component
@ConditionalOnProperty(
        prefix = VirusScanProperties.PREFIX,
        name = "enabled",
        havingValue = "false",
        matchIfMissing = true)
public class DisabledVirusScanner implements VirusScanner {

    @Override
    public ScanVerdict scan(InputStream content) {
        return ScanVerdict.CLEAN;
    }
}
