package com.suraj.groundly.upload.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Runs each upload path against real OpenSearch, S3 and SQS: a small file through the backend, a
 * larger one straight to S3, and a big one in parts. Each must land in S3, be recorded as uploaded
 * and announce itself on the document-uploaded queue. A real ClamAV daemon scans every file; it
 * knows two test-only signatures, so the two "marked" files below count as infected.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadFlowIT {

    private static final String BUCKET = "documents";
    private static final String QUEUE = "document-uploaded";
    private static final String UPLOADS = "/api/uploads";
    private static final int SMALL_FILE_MAX = 1024;
    private static final int MULTIPART_MIN = 6 * 1024 * 1024;
    private static final int PART_SIZE = 5 * 1024 * 1024;

    static final GenericContainer<?> OPENSEARCH =
            new GenericContainer<>("opensearchproject/opensearch:2")
                    .withEnv("discovery.type", "single-node")
                    .withEnv("DISABLE_SECURITY_PLUGIN", "true")
                    .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
                    .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
                    .withExposedPorts(9200)
                    .waitingFor(
                            Wait.forHttp("/_cluster/health")
                                    .forPort(9200)
                                    .withStartupTimeout(Duration.ofMinutes(3)));

    private static final int MARKED_SMALL_SIZE = 600;
    private static final int MARKED_DIRECT_SIZE = 48 * 1024;

    static final GenericContainer<?> CLAMAV =
            new GenericContainer<>("clamav/clamav:1.5.5")
                    .withCopyToContainer(
                            Transferable.of(
                                    signature(marked(MARKED_SMALL_SIZE), "Small")
                                            + signature(marked(MARKED_DIRECT_SIZE), "Direct")),
                            "/var/lib/clamav/groundly-test.hdb")
                    // Start clamd alone with the test signatures, without downloading the real
                    // ones.
                    .withCreateContainerCmdModifier(
                            cmd -> cmd.withEntrypoint("clamd").withCmd("--foreground"))
                    .withExposedPorts(3310)
                    .waitingFor(
                            Wait.forLogMessage(".*Self checking every.*", 1)
                                    .withStartupTimeout(Duration.ofMinutes(3)));

    static final LocalStackContainer LOCALSTACK =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3"))
                    .withServices(LocalStackContainer.Service.S3, LocalStackContainer.Service.SQS)
                    // Check upload link signatures the way S3 does, so a signed size is enforced.
                    .withEnv("S3_SKIP_SIGNATURE_VALIDATION", "0");

    static {
        OPENSEARCH.start();
        LOCALSTACK.start();
        CLAMAV.start();
        System.setProperty("aws.accessKeyId", LOCALSTACK.getAccessKey());
        System.setProperty("aws.secretAccessKey", LOCALSTACK.getSecretKey());
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String endpoint = LOCALSTACK.getEndpoint().toString();
        registry.add("aws.region", LOCALSTACK::getRegion);
        registry.add("aws.s3.enabled", () -> "true");
        registry.add("aws.s3.bucket-name", () -> BUCKET);
        registry.add("aws.s3.endpoint", () -> endpoint);
        registry.add("aws.s3.public-endpoint", () -> endpoint);
        registry.add("aws.s3.path-style-access-enabled", () -> "true");
        registry.add("aws.sqs.endpoint", () -> endpoint);
        registry.add("opensearch.enabled", () -> "true");
        registry.add("spring.data.elasticsearch.repositories.enabled", () -> "true");
        registry.add(
                "opensearch.uris",
                () -> "http://" + OPENSEARCH.getHost() + ":" + OPENSEARCH.getMappedPort(9200));
        registry.add("app.document-processing.publisher", () -> "sqs");
        registry.add("app.document-processing.queue-url", () -> queueUrl(QUEUE));
        registry.add("upload.small-file-max-bytes", () -> String.valueOf(SMALL_FILE_MAX));
        registry.add("upload.multipart-min-bytes", () -> String.valueOf(MULTIPART_MIN));
        registry.add("upload.multipart-part-size-bytes", () -> String.valueOf(PART_SIZE));
        registry.add("security.jwt.enabled", () -> "false");
        registry.add("app.virus-scan.enabled", () -> "true");
        registry.add("app.virus-scan.host", CLAMAV::getHost);
        registry.add("app.virus-scan.port", () -> String.valueOf(CLAMAV.getMappedPort(3310)));
    }

    @Autowired private TestRestTemplate rest;
    @Autowired private ObjectMapper mapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void createBucket() {
        try (S3Client s3 = s3()) {
            s3.createBucket(request -> request.bucket(BUCKET));
        }
    }

    @Test
    void aSmallPdfGoesThroughTheBackend() throws Exception {
        byte[] pdf = pdf(512);
        JsonNode initiated = initiate(pdf, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("BACKEND");
        String fileId = initiated.path("fileId").asText();

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add(
                "file",
                new ByteArrayResource(pdf) {
                    @Override
                    public String getFilename() {
                        return "small.pdf";
                    }
                });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> uploaded =
                rest.postForEntity(
                        UPLOADS + "/" + fileId + "/content",
                        new HttpEntity<>(form, headers),
                        String.class);

        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertUploaded(fileId, pdf.length);
    }

    @Test
    void aMediumPdfGoesStraightToS3() throws Exception {
        byte[] pdf = pdf(64 * 1024);
        JsonNode initiated = initiate(pdf, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("DIRECT_S3");
        String fileId = initiated.path("fileId").asText();

        HttpResponse<String> put =
                http.send(
                        HttpRequest.newBuilder(URI.create(initiated.path("uploadUrl").asText()))
                                .header("Content-Type", "application/pdf")
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(pdf))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(put.statusCode()).isEqualTo(200);

        ResponseEntity<String> completed =
                rest.postForEntity(UPLOADS + "/" + fileId + "/complete", null, String.class);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertUploaded(fileId, pdf.length);
    }

    @Test
    void aLargePdfIsUploadedInParts() throws Exception {
        byte[] pdf = pdf(MULTIPART_MIN + 1024);
        JsonNode initiated = initiate(pdf, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("MULTIPART");
        String fileId = initiated.path("fileId").asText();
        JsonNode partUrls = initiated.path("partUploadUrls");
        assertThat(partUrls).hasSize(2);

        List<Map<String, Object>> parts = new ArrayList<>();
        for (JsonNode part : partUrls) {
            int number = part.path("partNumber").asInt();
            int from = (number - 1) * PART_SIZE;
            byte[] slice = Arrays.copyOfRange(pdf, from, Math.min(pdf.length, from + PART_SIZE));
            HttpResponse<String> put =
                    http.send(
                            HttpRequest.newBuilder(URI.create(part.path("uploadUrl").asText()))
                                    .PUT(HttpRequest.BodyPublishers.ofByteArray(slice))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertThat(put.statusCode()).isEqualTo(200);
            parts.add(
                    Map.of(
                            "partNumber",
                            number,
                            "eTag",
                            put.headers().firstValue("ETag").orElseThrow()));
        }

        ResponseEntity<String> completed =
                rest.postForEntity(
                        UPLOADS + "/" + fileId + "/multipart/complete",
                        Map.of("parts", parts),
                        String.class);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertUploaded(fileId, pdf.length);
    }

    @Test
    void retryingAnInitiateReturnsTheSameFile() throws Exception {
        byte[] pdf = pdf(512);
        String key = UUID.randomUUID().toString();

        String first = initiate(pdf, key).path("fileId").asText();
        String second = initiate(pdf, key).path("fileId").asText();

        assertThat(second).isEqualTo(first);
    }

    @Test
    void unsupportedFileTypesAreRejected() throws Exception {
        Map<String, Object> request = initiateRequest(pdf(512), UUID.randomUUID().toString());
        request.put("contentType", "application/octet-stream");
        request.put("fileName", "tool.exe");

        ResponseEntity<String> response =
                rest.postForEntity(UPLOADS + "/initiate", request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void anUnknownFileIsNotFound() {
        ResponseEntity<String> response =
                rest.getForEntity(UPLOADS + "/" + UUID.randomUUID(), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aDirectUploadLargerThanDeclaredIsRefusedByStorage() throws Exception {
        byte[] declared = pdf(64 * 1024);
        JsonNode initiated = initiate(declared, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("DIRECT_S3");
        String fileId = initiated.path("fileId").asText();

        HttpResponse<String> put =
                http.send(
                        HttpRequest.newBuilder(URI.create(initiated.path("uploadUrl").asText()))
                                .header("Content-Type", "application/pdf")
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(pdf(256 * 1024)))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        assertThat(put.statusCode()).isEqualTo(403);
        ResponseEntity<String> completed =
                rest.postForEntity(UPLOADS + "/" + fileId + "/complete", null, String.class);
        assertThat(completed.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void completingAFileThatWasNeverSentFails() throws Exception {
        byte[] pdf = pdf(64 * 1024);
        String fileId = initiate(pdf, UUID.randomUUID().toString()).path("fileId").asText();

        ResponseEntity<String> response =
                rest.postForEntity(UPLOADS + "/" + fileId + "/complete", null, String.class);

        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void aMarkedSmallFileIsNotKept() throws Exception {
        byte[] file = marked(MARKED_SMALL_SIZE);
        JsonNode initiated = initiate(file, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("BACKEND");
        String fileId = initiated.path("fileId").asText();

        ResponseEntity<String> uploaded =
                rest.postForEntity(UPLOADS + "/" + fileId + "/content", form(file), String.class);

        assertThat(uploaded.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(status(fileId)).isEqualTo("FAILED");
    }

    @Test
    void aMarkedFileSentStraightToS3IsRemoved() throws Exception {
        byte[] file = marked(MARKED_DIRECT_SIZE);
        JsonNode initiated = initiate(file, UUID.randomUUID().toString());
        assertThat(initiated.path("strategy").asText()).isEqualTo("DIRECT_S3");
        String fileId = initiated.path("fileId").asText();
        put(initiated.path("uploadUrl").asText(), file);

        ResponseEntity<String> completed =
                rest.postForEntity(UPLOADS + "/" + fileId + "/complete", null, String.class);

        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertRemoved(fileId);
    }

    @Test
    void aFileOfAnotherKindSentStraightToS3IsRemoved() throws Exception {
        byte[] declared = pdf(64 * 1024);
        JsonNode initiated = initiate(declared, UUID.randomUUID().toString());
        String fileId = initiated.path("fileId").asText();
        byte[] program = declared.clone();
        program[0] = 'M';
        program[1] = 'Z';
        program[2] = 0;
        put(initiated.path("uploadUrl").asText(), program);

        ResponseEntity<String> completed =
                rest.postForEntity(UPLOADS + "/" + fileId + "/complete", null, String.class);

        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertRemoved(fileId);
    }

    private void assertRemoved(String fileId) throws Exception {
        JsonNode metadata =
                mapper.readTree(rest.getForObject(UPLOADS + "/" + fileId, String.class));
        assertThat(metadata.path("status").asText()).isEqualTo("FAILED");
        String key = metadata.path("s3Key").asText();
        try (S3Client s3 = s3()) {
            assertThat(s3.listObjectsV2(request -> request.bucket(BUCKET).prefix(key)).contents())
                    .isEmpty();
        }
    }

    private String status(String fileId) throws Exception {
        return mapper.readTree(rest.getForObject(UPLOADS + "/" + fileId, String.class))
                .path("status")
                .asText();
    }

    private void put(String url, byte[] content) throws Exception {
        HttpResponse<String> put =
                http.send(
                        HttpRequest.newBuilder(URI.create(url))
                                .header("Content-Type", "application/pdf")
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(put.statusCode()).isEqualTo(200);
    }

    private static HttpEntity<MultiValueMap<String, Object>> form(byte[] content) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add(
                "file",
                new ByteArrayResource(content) {
                    @Override
                    public String getFilename() {
                        return "marked.pdf";
                    }
                });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return new HttpEntity<>(form, headers);
    }

    /** A PDF-looking file with its own filler, so only these files match the test signatures. */
    private static byte[] marked(int size) {
        byte[] bytes = pdf(size);
        for (int i = 16; i < size; i++) {
            bytes[i] = (byte) ('A' + i % 26);
        }
        return bytes;
    }

    /** One ClamAV hash signature line: md5, size and a name. */
    private static String signature(byte[] content, String name) {
        try {
            String md5 = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(content));
            return md5 + ":" + content.length + ":Groundly.Test." + name + "\n";
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void assertUploaded(String fileId, long size) throws Exception {
        JsonNode metadata =
                mapper.readTree(rest.getForObject(UPLOADS + "/" + fileId, String.class));
        assertThat(metadata.path("status").asText()).isEqualTo("UPLOADED");
        String key = metadata.path("s3Key").asText();
        try (S3Client s3 = s3()) {
            assertThat(s3.headObject(request -> request.bucket(BUCKET).key(key)).contentLength())
                    .isEqualTo(size);
        }
        JsonNode event = receive(fileId);
        assertThat(event.path("s3Key").asText()).isEqualTo(key);
        assertThat(event.path("s3Bucket").asText()).isEqualTo(BUCKET);
    }

    private JsonNode initiate(byte[] pdf, String idempotencyKey) throws Exception {
        ResponseEntity<String> response =
                rest.postForEntity(
                        UPLOADS + "/initiate", initiateRequest(pdf, idempotencyKey), String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        return mapper.readTree(response.getBody());
    }

    private static Map<String, Object> initiateRequest(byte[] pdf, String idempotencyKey)
            throws Exception {
        Map<String, Object> request = new HashMap<>();
        request.put("bookId", "book-1");
        request.put("title", "Test document");
        request.put("fileName", "test.pdf");
        request.put("contentType", "application/pdf");
        request.put("size", pdf.length);
        request.put("uploadedBy", "tester");
        request.put("idempotencyKey", idempotencyKey);
        request.put(
                "checksum",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)));
        return request;
    }

    private JsonNode receive(String fileId) {
        JsonNode[] found = new JsonNode[1];
        try (SqsClient sqs = sqs()) {
            await().atMost(Duration.ofSeconds(30))
                    .until(
                            () -> {
                                for (Message message :
                                        sqs.receiveMessage(
                                                        request ->
                                                                request.queueUrl(queueUrl(QUEUE))
                                                                        .maxNumberOfMessages(10)
                                                                        .waitTimeSeconds(1))
                                                .messages()) {
                                    JsonNode event = mapper.readTree(message.body());
                                    if (fileId.equals(event.path("documentId").asText())) {
                                        found[0] = event;
                                    }
                                }
                                return found[0] != null;
                            });
        }
        return found[0];
    }

    /** A file that starts like a PDF, padded to the given size. */
    private static byte[] pdf(int size) {
        byte[] bytes = new byte[size];
        byte[] header = "%PDF-1.7\n".getBytes();
        System.arraycopy(header, 0, bytes, 0, header.length);
        for (int i = header.length; i < size; i++) {
            bytes[i] = (byte) ('a' + i % 26);
        }
        return bytes;
    }

    private static S3Client s3() {
        return S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .forcePathStyle(true)
                .credentialsProvider(credentials())
                .build();
    }

    private static SqsClient sqs() {
        return SqsClient.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(credentials())
                .build();
    }

    private static StaticCredentialsProvider credentials() {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey()));
    }

    private static String queueUrl(String name) {
        try (SqsClient sqs = sqs()) {
            return sqs.createQueue(request -> request.queueName(name)).queueUrl();
        }
    }
}
