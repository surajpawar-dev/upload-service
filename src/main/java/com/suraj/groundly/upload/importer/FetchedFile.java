package com.suraj.groundly.upload.importer;

import java.net.URI;

/**
 * What a link returned: its bytes, the content type and file name the site gave, and where it ended
 * up.
 */
public record FetchedFile(
        byte[] content, String contentType, String dispositionName, URI finalUri) {}
