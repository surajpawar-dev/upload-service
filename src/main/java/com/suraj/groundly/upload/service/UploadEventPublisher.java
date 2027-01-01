package com.suraj.groundly.upload.service;

import com.suraj.groundly.upload.infrastructure.opensearch.document.FileDocument;

public interface UploadEventPublisher {

    void publishUploadCompleted(FileDocument document);
}
