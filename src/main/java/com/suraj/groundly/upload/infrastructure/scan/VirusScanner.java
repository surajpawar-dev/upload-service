package com.suraj.groundly.upload.infrastructure.scan;

import java.io.InputStream;

/** Checks a file for malware before it is kept. */
public interface VirusScanner {

    /**
     * Reads the content to its end and says whether it is clean.
     *
     * @throws VirusScanUnavailableException when the scanner can't give an answer
     */
    ScanVerdict scan(InputStream content);
}
