package com.suraj.groundly.upload.common.constants;

public final class ApplicationConstants {

    public static final String TRUE = "true";
    public static final String FORWARD_SLASH = "/";
    public static final String HYPHEN = "-";

    private ApplicationConstants() {}

    public static final class Aws {

        public static final String REGION_DEFAULT = "eu-north-1";
        public static final String S3_PROPERTY_PREFIX = "aws.s3";

        private Aws() {}
    }

    public static final class OpenSearch {

        public static final String FILES_INDEX = "files";

        private OpenSearch() {}
    }

    public static final class Property {

        public static final String AWS_PREFIX = "aws";
        public static final String UPLOAD_PREFIX = "upload";
        public static final String ENABLED = "enabled";

        private Property() {}
    }

    /** Routes of the upload API. */
    public static final class Routes {

        public static final String UPLOADS = "/api/uploads";
        public static final String INITIATE = "/initiate";
        public static final String FILE = "/{fileId}";
        public static final String USAGE = "/usage";
        public static final String CONTENT = "/{fileId}/content";
        public static final String COMPLETE = "/{fileId}/complete";
        public static final String COMPLETE_MULTIPART = "/{fileId}/multipart/complete";
        public static final String IMPORT = "/import";

        private Routes() {}
    }

    /** Paths that stay open when sign-in is on. */
    public static final class Web {

        public static final String ACTUATOR_HEALTH_ROOT = "/actuator/health";
        public static final String ACTUATOR_HEALTH = "/actuator/health/**";
        public static final String ACTUATOR_INFO = "/actuator/info";
        public static final String ACTUATOR_PROMETHEUS = "/actuator/prometheus";
        public static final String OPENAPI = "/v3/api-docs/**";
        public static final String SWAGGER_UI = "/swagger-ui/**";
        public static final String SWAGGER_HTML = "/swagger-ui.html";
        public static final String ERROR = "/error";

        private Web() {}
    }

    public static final class Upload {

        public static final long SMALL_FILE_MAX_BYTES = 10L * 1024L * 1024L;
        public static final long MULTIPART_MIN_BYTES = 100L * 1024L * 1024L;
        public static final long MULTIPART_PART_SIZE_BYTES = 10L * 1024L * 1024L;
        public static final int PRESIGNED_URL_EXPIRATION_MINUTES = 15;
        public static final String CHECKSUM_ALGORITHM = "SHA-256";

        private Upload() {}
    }

    public static final class ErrorMessage {

        public static final String FILE_NOT_FOUND = "File metadata was not found";
        public static final String BACKEND_UPLOAD_REQUIRED =
                "This file must be uploaded through the backend upload endpoint";
        public static final String BACKEND_UPLOAD_NOT_ALLOWED =
                "This file is not configured for backend upload";
        public static final String MULTIPART_UPLOAD_REQUIRED =
                "This file must be completed through multipart upload";
        public static final String MULTIPART_UPLOAD_NOT_ALLOWED =
                "This file is not configured for multipart upload";
        public static final String S3_OBJECT_NOT_FOUND = "S3 object was not found";
        public static final String UNSUPPORTED_FILE_TYPE =
                "Only PDF, Word (.docx), plain text, Markdown and HTML uploads are supported";
        public static final String FILE_SIZE_EXCEEDED = "File size exceeds the configured limit";
        public static final String BACKEND_FILE_METADATA_MISMATCH =
                "Uploaded file does not match initiated metadata";
        public static final String IDEMPOTENCY_KEY_CONFLICT =
                "Idempotency key was already used with different upload metadata";
        public static final String MULTIPART_PARTS_INVALID =
                "The uploaded parts do not match the multipart upload";
        public static final String STORAGE_FAILED = "File storage could not be reached";
        public static final String STORAGE_CIRCUIT_OPEN =
                "File storage is failing, so calls are paused for a short while";
        public static final String CHECKSUM_REQUIRED =
                "checksum is required before submitting document for processing";
        public static final String UPLOADED_BY_REQUIRED =
                "uploadedBy is required when sign-in is turned off";
        public static final String QUEUE_URL_MISSING =
                "app.document-processing.queue-url must be set when the publisher is sqs";
        public static final String EVENT_SERIALIZATION_FAILED =
                "The document-uploaded event could not be written as JSON";
        public static final String EVENT_PUBLISH_FAILED =
                "The file could not be sent for processing. Call complete again to retry.";
        public static final String STORED_FILE_MISMATCH =
                "The uploaded file is not the kind or size that was declared, so it was removed";
        public static final String FILE_INFECTED =
                "The virus scanner flagged this file, so it was not kept";

        private ErrorMessage() {}
    }
}
