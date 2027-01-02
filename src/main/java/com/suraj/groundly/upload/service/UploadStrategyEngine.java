package com.suraj.groundly.upload.service;

import com.suraj.groundly.upload.common.enums.UploadStrategy;
import com.suraj.groundly.upload.common.properties.UploadProperties;
import org.springframework.stereotype.Component;

@Component
public class UploadStrategyEngine {

    private final UploadProperties properties;

    public UploadStrategyEngine(UploadProperties properties) {
        this.properties = properties;
    }

    public UploadStrategy determine(long fileSize) {
        if (fileSize <= properties.getSmallFileMaxBytes()) {
            return UploadStrategy.BACKEND;
        }
        if (fileSize < properties.getMultipartMinBytes()) {
            return UploadStrategy.DIRECT_S3;
        }
        return UploadStrategy.MULTIPART;
    }

    public int calculatePartCount(long fileSize) {
        return (int) Math.ceil((double) fileSize / properties.getMultipartPartSizeBytes());
    }

    /** The size of one part (numbered from 1): the part size, or what is left for the last. */
    public long partLength(long fileSize, int partNumber) {
        long partSize = properties.getMultipartPartSizeBytes();
        long start = (partNumber - 1L) * partSize;
        return Math.max(0, Math.min(partSize, fileSize - start));
    }
}
