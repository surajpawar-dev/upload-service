package com.suraj.groundly.upload.importer;

import com.suraj.groundly.upload.common.properties.UploadProperties;
import com.suraj.groundly.upload.dto.FileMetadataResponse;
import com.suraj.groundly.upload.dto.InitiateUploadRequest;
import com.suraj.groundly.upload.dto.InitiateUploadResponse;
import com.suraj.groundly.upload.exception.ErrorCode;
import com.suraj.groundly.upload.platform.aop.Audited;
import com.suraj.groundly.upload.service.FileUploadService;
import com.suraj.groundly.upload.service.usage.UploadCaller;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Brings a document in from a link. The file is downloaded here, then goes through the same
 * start-and-upload steps as a file picked in the browser, so limits, type checks and processing all
 * work the same way.
 */
@Service
public class LinkImportService {

    private static final Logger log = LoggerFactory.getLogger(LinkImportService.class);
    private static final String AUDIT_IMPORT = "upload.import";
    private static final String DEFAULT_BOOK = "default";
    private static final String IDEMPOTENCY_PREFIX = "import-";
    private static final String CHECKSUM_ALGORITHM = "SHA-256";

    private final LinkImportProperties properties;
    private final UploadProperties uploadProperties;
    private final LinkResolver resolver;
    private final RemoteFileFetcher fetcher;
    private final ImportedFileNamer namer;
    private final FileUploadService uploads;
    private final UploadCaller caller;

    public LinkImportService(
            LinkImportProperties properties,
            UploadProperties uploadProperties,
            LinkResolver resolver,
            RemoteFileFetcher fetcher,
            ImportedFileNamer namer,
            FileUploadService uploads,
            UploadCaller caller) {
        this.properties = properties;
        this.uploadProperties = uploadProperties;
        this.resolver = resolver;
        this.fetcher = fetcher;
        this.namer = namer;
        this.uploads = uploads;
        this.caller = caller;
    }

    @Audited(action = AUDIT_IMPORT)
    public FileMetadataResponse importLink(LinkImportRequest request) {
        if (!properties.isEnabled()) {
            throw new LinkImportException(ErrorCode.LINK_IMPORT_DISABLED, ImportMessages.DISABLED);
        }
        ResolvedLink link = resolver.resolve(request.url());
        // Checked before the download, so someone out of uploads cannot keep the server fetching.
        caller.checkCanImport(caller.id().orElse(request.uploadedBy()));
        long maxBytes =
                Math.min(
                        properties.getMaxBytes(),
                        Math.min(
                                uploadProperties.getSmallFileMaxBytes(),
                                uploadProperties.getMaxFileSizeBytes()));
        FetchedFile fetched = fetcher.fetch(link.downloadUri(), maxBytes);
        ImportedFileNamer.NamedFile named = namer.name(fetched, request.title());
        log.info(
                "Link import fetched source={} host={} type={} size={}",
                link.source(),
                fetched.finalUri().getHost(),
                named.type(),
                fetched.content().length);

        InitiateUploadRequest start = new InitiateUploadRequest();
        start.setBookId(DEFAULT_BOOK);
        start.setTitle(named.title());
        start.setFileName(named.fileName());
        start.setContentType(named.contentType());
        start.setSize((long) fetched.content().length);
        start.setUploadedBy(request.uploadedBy());
        start.setChecksum(sha256(fetched.content()));
        start.setIdempotencyKey(IDEMPOTENCY_PREFIX + UUID.randomUUID());
        InitiateUploadResponse started = uploads.initiateUpload(start);
        return uploads.uploadThroughBackend(
                started.getFileId(),
                new InMemoryMultipartFile(
                        named.fileName(), named.contentType(), fetched.content()));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance(CHECKSUM_ALGORITHM).digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(CHECKSUM_ALGORITHM + " is not available", ex);
        }
    }
}
