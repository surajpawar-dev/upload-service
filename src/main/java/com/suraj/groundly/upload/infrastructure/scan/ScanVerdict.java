package com.suraj.groundly.upload.infrastructure.scan;

/** What the virus scanner said about a file: clean, or the name of what it found. */
public record ScanVerdict(boolean clean, String threat) {

    public static final ScanVerdict CLEAN = new ScanVerdict(true, null);

    public static ScanVerdict infected(String threat) {
        return new ScanVerdict(false, threat);
    }
}
