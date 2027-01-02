# Groundly Upload Service

Spring Boot service that receives document uploads (PDF, Word `.docx`, plain text, Markdown and
HTML), stores them in Amazon S3, keeps upload metadata in
OpenSearch, and tells `groundly-document-processing-service` that a new file is ready by sending a
message to the `document-uploaded` SQS queue.

A file is accepted only when its extension and its content type name the same type. A file sent
through the backend must also start the way that type does: `%PDF-` for a PDF, a zip header for a
`.docx` file, and no zero bytes in the first 512 bytes for text, Markdown and HTML.

| Type | Extensions | Content types |
|---|---|---|
| PDF | `.pdf` | `application/pdf` |
| Word | `.docx` | `application/vnd.openxmlformats-officedocument.wordprocessingml.document` |
| Plain text | `.txt` | `text/plain` |
| Markdown | `.md`, `.markdown` | `text/markdown`, `text/x-markdown`, `text/plain` |
| HTML | `.html`, `.htm` | `text/html` |

It does not extract text, chunk, embed or answer questions. Those steps belong to the other
services of the Groundly.

## Where it fits

```text
client / groundly-ui ──► groundly-upload-service ──► S3 bucket (the PDF)
                          │
                          └─► SQS document-uploaded ──► groundly-document-processing-service
```

The `fileId` this service returns is the document id used by every other service, so the same id
works for status checks, reprocessing and scoping a question to one document.

## Prerequisites

| Tool | Version | Needed for |
| --- | --- | --- |
| JDK | 21 | Building and running from source |
| Maven | none to install | The Maven wrapper (`./mvnw`, `mvnw.cmd`) downloads Maven 3.9 |
| Docker with Docker Compose v2 | Docker 24+ | Running the platform or the local infrastructure |
| curl | any | The smoke test below |

The service needs these at runtime:

- an S3 bucket (LocalStack locally),
- an SQS queue named `document-uploaded` (LocalStack locally),
- OpenSearch 2.x for upload metadata.

## Required configuration

Everything this service needs from outside, where it comes from on your machine, and what to
create in a real AWS account.

| Resource | Default name | Locally | In AWS (dev, sit, uat, prod) |
| --- | --- | --- | --- |
| S3 bucket | `documents` | Created by LocalStack's init script, with CORS | Create it once (below). Must be the same bucket the processing service reads |
| S3 bucket CORS | allow `GET`, `PUT`, `POST`, `HEAD` from the UI's origin | Set by the init script | Needed only for direct browser uploads (files over 10 MB) |
| SQS queue | `document-uploaded` | Created by the init script | Create it with a dead-letter queue (below) |
| SQS dead-letter queue | `document-uploaded-dlq` | Created by the init script | Create it, then point `document-uploaded` at it |
| OpenSearch index | `files` | Created by the service on startup | The same: the service creates it if it is missing. The OpenSearch user needs permission to create it |
| AWS credentials | none | `test` / `test` (LocalStack accepts anything) | An IAM role on the service (ECS task role, EKS IRSA or EC2 instance profile) |
| Auth service | `groundly-auth-service` | Off locally (`SECURITY_JWT_ENABLED=false`). The parent platform turns it on and runs the auth service on port 8084 | `groundly-auth-service` on an internal address. Login is on by default in dev, sit, uat and prod |

### Environment variables you must set

| Variable | Locally | In AWS | Meaning |
| --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | optional (`local`) | **required**: `dev`, `sit`, `uat` or `prod` | Picks the settings profile |
| `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` | **required**: `test` / `test` | not set (the IAM role is used) | AWS credentials |
| `AWS_REGION` | optional (`us-east-1`) | **required** | Region of the bucket and queue |
| `AWS_S3_BUCKET` | optional (`documents`) | **required** | Bucket name |
| `DOCUMENT_UPLOADED_QUEUE_URL` | optional (LocalStack URL) | **required** | Full queue URL, like `https://sqs.<region>.amazonaws.com/<account-id>/document-uploaded` |
| `OPENSEARCH_URIS` | optional (`http://localhost:9200`) | **required** | OpenSearch address, `https://…` |
| `OPENSEARCH_USERNAME` / `OPENSEARCH_PASSWORD` | not needed | required if fine-grained access control is on | OpenSearch login |
| `CORS_ALLOWED_ORIGINS` | optional | **required** if the UI is on another origin | The UI's address, like `https://groundly.example.com` |
| `AWS_S3_ENDPOINT` / `AWS_SQS_ENDPOINT` | LocalStack URL | **leave empty** | Endpoint overrides, for LocalStack only |
| `SECURITY_JWT_ISSUER_URI` | not needed | **required** while login is on | The auth service's `AUTH_ISSUER`, for example `https://auth.internal.example.com` |
| `AUTH_TOKEN_URI` / `AUTH_CLIENT_SECRET` | not needed | **required** only with `DOCUMENT_PROCESSING_PUBLISHER=http` and login on | The auth service's `/oauth2/token` and the `upload-service` secret |

Everything else in [Configuration](#configuration) has a working default.

### Create the AWS resources

With the AWS CLI signed in to the target account (replace the region, account id and UI
origin):

```bash
REGION=us-east-1
BUCKET=documents            # S3 bucket names are global, so you will likely need a unique one

aws s3api create-bucket --bucket "$BUCKET" --region "$REGION"   # outside us-east-1 add:
#   --create-bucket-configuration LocationConstraint=$REGION
aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration \
  BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
aws s3api put-bucket-cors --bucket "$BUCKET" --cors-configuration '{"CORSRules":[{
  "AllowedOrigins":["https://groundly.example.com"],"AllowedMethods":["GET","PUT","POST","HEAD"],
  "AllowedHeaders":["*"],"ExposeHeaders":["ETag"],"MaxAgeSeconds":3000}]}'

DLQ_URL=$(aws sqs create-queue --queue-name document-uploaded-dlq --query QueueUrl --output text)
DLQ_ARN=$(aws sqs get-queue-attributes --queue-url "$DLQ_URL" --attribute-names QueueArn \
  --query Attributes.QueueArn --output text)
aws sqs create-queue --queue-name document-uploaded --attributes "{\"VisibilityTimeout\":\"300\",
  \"RedrivePolicy\":\"{\\\"deadLetterTargetArn\\\":\\\"$DLQ_ARN\\\",\\\"maxReceiveCount\\\":\\\"5\\\"}\"}"
```

The parent repository's README has one script that creates the resources for all services.

IAM policy for this service's role:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["s3:PutObject", "s3:GetObject", "s3:AbortMultipartUpload", "s3:ListMultipartUploadParts"],
      "Resource": "arn:aws:s3:::documents/*"
    },
    {
      "Effect": "Allow",
      "Action": "sqs:SendMessage",
      "Resource": "arn:aws:sqs:us-east-1:<account-id>:document-uploaded"
    }
  ]
}
```

## Quick start

### Option 1: run the whole platform (recommended)

From the parent `document-rag-platform` folder:

```bash
docker compose up -d --build
```

This service is then on http://localhost:8080. The parent README explains the rest of the stack.

### Option 2: run this service on its own

This folder has its own `docker-compose.yml` with only what this service needs: LocalStack
(S3 bucket `documents` and the SQS queues, created by `localstack/init/ready.d/init-aws.sh`) and
OpenSearch. You don't need the parent folder or any other service.

1. Start the infrastructure:

   ```bash
   docker compose up -d
   docker compose ps      # wait until localstack and opensearch show "healthy"
   ```

2. Run the service from source with the `local` profile (the default). It already points at
   LocalStack on `localhost:4566` and OpenSearch on `localhost:9200`.

   Linux or macOS:

   ```bash
   export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   ```

   Windows PowerShell:

   ```powershell
   $env:AWS_ACCESS_KEY_ID = "test"; $env:AWS_SECRET_ACCESS_KEY = "test"
   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
   ```

   In IntelliJ IDEA, set the active profile to `local` and add the two variables to the run
   configuration.

   To run the service in Docker too, instead of from source:
   `docker compose --profile app up -d --build`.

3. Check it is up: `curl http://localhost:8080/actuator/health` should return `{"status":"UP"...}`.

4. Follow [Test it](#test-it). The upload event stays on the `document-uploaded` queue, because
   no processing service is reading it. That is how you check this service alone.

5. Stop everything and delete the data: `docker compose down -v`.

### Option 3: run with no Docker at all

Useful for front-end work. Metadata is kept in memory, files are written to
`./data/uploads`, and the upload event is only logged:

```bash
AWS_S3_ENABLED=false OPENSEARCH_ENABLED=false DOCUMENT_PROCESSING_PUBLISHER=logging \
  ./mvnw spring-boot:run
```

PowerShell:

```powershell
$env:AWS_S3_ENABLED = "false"; $env:OPENSEARCH_ENABLED = "false"; $env:DOCUMENT_PROCESSING_PUBLISHER = "logging"
.\mvnw.cmd spring-boot:run
```

Only the backend upload strategy (files up to 10 MB) works in this mode, because presigned S3 URLs
need S3.

## Configuration

Settings live in `src/main/resources/application.properties`, with profile overrides in
`application-local.properties`, `application-cloud.properties` (shared by dev, sit, uat and prod) and one small file per environment. Every setting can be overridden
with an environment variable.

Copy `.env.example` to `.env` to keep your own values. Spring Boot does not read `.env` by itself,
so load it into your shell first (`set -a; . ./.env; set +a` in bash) or use your IDE's env file
support. `.env` is git-ignored.

| Variable | Default (`local` profile) | Purpose |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local` | `local` for LocalStack and local OpenSearch, `dev`, `sit`, `uat` or `prod` for a shared environment |
| `SERVER_PORT` | `8080` | HTTP port |
| `AWS_REGION` | `us-east-1` | Region for S3 and SQS |
| `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` | none | Use `test` / `test` for LocalStack. In AWS, use an IAM role instead |
| `AWS_S3_ENABLED` | `true` | `false` stores files on local disk instead of S3 |
| `AWS_S3_BUCKET` | `documents` | Bucket for uploaded documents |
| `AWS_S3_ENDPOINT` | `http://localhost:4566` | S3 endpoint override. Leave empty in AWS |
| `AWS_S3_PUBLIC_ENDPOINT` | empty | Host used in presigned URLs when the browser reaches S3 at a different address than the service, as in Docker (`http://localhost:4566`) |
| `AWS_S3_PATH_STYLE_ACCESS_ENABLED` | `true` | Path-style S3 URLs, needed for LocalStack |
| `AWS_SQS_ENDPOINT` | `http://localhost:4566` | SQS endpoint override. Leave empty in AWS |
| `DOCUMENT_PROCESSING_PUBLISHER` | `sqs` | How processing is triggered: `sqs`, `http` (calls the processing API directly) or `logging` (no trigger) |
| `DOCUMENT_UPLOADED_QUEUE_URL` | `http://localhost:4566/000000000000/document-uploaded` | Queue the upload event goes to |
| `DOCUMENT_PROCESSING_BASE_URL` | `http://localhost:8081` | Processing service URL, used only with the `http` publisher |
| `DOCUMENT_PROCESSING_LANGUAGE` | `en` | Language sent with each document |
| `OPENSEARCH_ENABLED` | `true` | `false` keeps metadata in memory |
| `OPENSEARCH_URIS` | `http://localhost:9200` | OpenSearch address |
| `OPENSEARCH_USERNAME` / `OPENSEARCH_PASSWORD` | empty | OpenSearch credentials, if security is on |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Origins allowed to call the API from a browser |
| `UPLOAD_SMALL_FILE_MAX_BYTES` | `10485760` (10 MB) | Largest file sent through the service itself |
| `UPLOAD_MULTIPART_MIN_BYTES` | `104857600` (100 MB) | Smallest file that uses S3 multipart upload |
| `UPLOAD_MULTIPART_PART_SIZE_BYTES` | `10485760` (10 MB) | Multipart part size |
| `UPLOAD_PRESIGNED_URL_EXPIRATION_MINUTES` | `15` | How long presigned URLs stay valid |
| `UPLOAD_MAX_FILE_SIZE_BYTES` | `1048576000` (1 GB) | Largest accepted file |
| `UPLOAD_DAILY_LIMIT` | `100` | Uploads one signed-in person may start each day; `0` turns the limit off. Admins and services have none |
| `STORAGE_LIMIT_BYTES` | `1073741824` (1 GB) | Total size of the documents one person may keep; `0` turns the limit off |
| `UPLOAD_BURST_LIMIT` / `IMPORT_BURST_LIMIT` | `20` / `5` | Uploads and link imports one person may start per `USAGE_BURST_WINDOW`; `0` turns one off. See [Usage limits](#usage-limits) |
| `USAGE_BURST_WINDOW` | `PT1M` | Length of the short-term window |
| `USAGE_TIME_ZONE` | `UTC` | Where the day starts and ends for the daily limit |
| `VIRUS_SCAN_ENABLED` | `false` | Send every file to a ClamAV daemon before it is kept. See [Virus scan](#virus-scan) |
| `CLAMAV_HOST` / `CLAMAV_PORT` | `localhost` / `3310` | Where clamd listens |
| `CLAMAV_READ_TIMEOUT` | `2m` | How long to wait for a verdict. A 1 GB file can take several minutes |
| `STORAGE_LOCAL_DIRECTORY` | `./data/uploads` | Folder used when `AWS_S3_ENABLED=false` |
| `SECURITY_JWT_ENABLED` | `false` (`true` in dev, sit, uat and prod) | Require a token from `groundly-auth-service` on every API call. Health and API docs stay open |
| `SECURITY_JWT_ISSUER_URI` | `http://localhost:8084` | Expected `iss` claim. Must equal `AUTH_ISSUER` on the auth service |
| `SECURITY_JWT_JWK_SET_URI` | `<issuer>/.well-known/jwks.json` | Where the public keys are, when the issuer address is not reachable from this service (in Docker, `http://auth-service:8080/.well-known/jwks.json`) |
| `SECURITY_JWT_AUDIENCE` | `groundly` | Expected `aud` claim |
| `AUTH_TOKEN_URI` | `http://localhost:8084/oauth2/token` | Where this service gets its own token |
| `AUTH_CLIENT_ID` / `AUTH_CLIENT_SECRET` | `upload-service` / empty | This service's account on the auth service. With an empty secret, calls go out without a token |

Spring's own multipart limit is 100 MB (`spring.servlet.multipart.max-file-size`). Raise it too if
you raise `UPLOAD_SMALL_FILE_MAX_BYTES` above 100 MB.

## Login

With `SECURITY_JWT_ENABLED=true`, every API call needs `Authorization: Bearer <token>` with a
token signed by `groundly-auth-service`. Calls come from the UI. Outgoing calls: Its own token only when `DOCUMENT_PROCESSING_PUBLISHER=http`; the SQS hand-off needs none.

The service checks the signature against the auth service's public keys (fetched on the first
request and cached, so startup does not wait for the auth service), the expiry, the issuer and
the audience. Health checks, metrics and the API docs stay open.

```bash
TOKEN=$(curl -s -X POST http://localhost:8084/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"admin@groundly.local","password":"admin12345"}' | jq -r .accessToken)
```

Then add `-H "Authorization: Bearer $TOKEN"` to the requests below. With login off (the local
default) the requests work as they are.

## Test it

With the service running and LocalStack up, use any PDF under 10 MB. The commands are for bash
(on Windows, use Git Bash or WSL):

```bash
FILE=test.pdf
SIZE=$(wc -c < "$FILE")

# 1. Create the upload record. The response holds fileId and strategy (BACKEND for small files).
curl -s -X POST http://localhost:8080/api/uploads/initiate \
  -H 'Content-Type: application/json' \
  -d "{\"bookId\":\"book-1\",\"title\":\"Test\",\"fileName\":\"$FILE\",\"contentType\":\"application/pdf\",
       \"size\":$SIZE,\"uploadedBy\":\"me\",\"idempotencyKey\":\"try-$(date +%s)\"}"

# 2. Send the file. Use the fileId from step 1.
curl -s -X POST http://localhost:8080/api/uploads/<fileId>/content -F "file=@$FILE;type=application/pdf"

# 3. The status is now UPLOADED.
curl -s http://localhost:8080/api/uploads/<fileId>
```

Check that the message reached the queue (it will already be gone if the processing service is
running and picked it up):

```bash
docker compose exec localstack awslocal sqs get-queue-attributes \
  --queue-url http://localhost:4566/000000000000/document-uploaded \
  --attribute-names ApproximateNumberOfMessages
```

## Build, test and format

```bash
./mvnw verify                                  # format check, unit and integration tests, coverage gate
./mvnw spotless:apply                          # fix formatting (google-java-format, AOSP style)
./mvnw org.owasp:dependency-check-maven:check  # known-vulnerability scan (set NVD_API_KEY)
```

`verify` runs the integration tests with Testcontainers, so Docker must be running. It fails when
coverage drops below 80% of lines or 65% of branches. The report is in `target/site/jacoco/`.

GitHub Actions (`.github/workflows/ci.yml`) runs on every pull request and every push to `main`,
`dev`, `sit`, `uat` and `prod`:

- `verify`, an upload of the coverage report and a Docker image build
- on `main`, `dev`, `sit`, `uat` and `prod`, the image is published as
  `ghcr.io/surajpawar-dev/groundly-upload-service:<branch>-<run number>` (such as `dev-42`), plus
  `sha-<commit>` and `<branch>` for the newest. Deploy the numbered tag, so a rollback is picking
  the previous number
- the dependency scan, which fails on a known vulnerability scored 7 or higher and also runs
  every Monday. A checked finding that does not apply goes in `dependency-check-suppressions.xml`
  with a note and a review date
- a Sonar analysis, when the repository has a `SONAR_TOKEN` secret and a `SONAR_HOST_URL`
  variable

## API

Swagger UI is at http://localhost:8080/swagger-ui.html and the OpenAPI document at
http://localhost:8080/v3/api-docs. `API_DOCUMENTATION.md` has front-end and Postman examples.
Health, info and metrics are under `/actuator`.

## Endpoint Structure

Base path:

```text
/api/uploads
```

| Method | Endpoint | Purpose |
| --- | --- | --- |
| `POST` | `/api/uploads/initiate` | Create metadata and receive the selected upload strategy. |
| `POST` | `/api/uploads/{fileId}/content` | Upload a small file through the backend. |
| `POST` | `/api/uploads/{fileId}/complete` | Complete a direct S3 upload after the browser uploads to S3. |
| `POST` | `/api/uploads/{fileId}/multipart/complete` | Complete a multipart S3 upload. |
| `GET` | `/api/uploads/{fileId}` | Fetch upload metadata. |
| `GET` | `/api/uploads/usage` | Uploads started today and storage used, against the caller's limits. |

There are no download, text extraction, embedding, vector, or chat endpoints in this service.

## Upload Strategy Selection

The service chooses the upload strategy from the requested file size:

| Size condition | Strategy |
| --- | --- |
| `size <= UPLOAD_SMALL_FILE_MAX_BYTES` | `BACKEND` |
| `size < UPLOAD_MULTIPART_MIN_BYTES` | `DIRECT_S3` |
| `size >= UPLOAD_MULTIPART_MIN_BYTES` | `MULTIPART` |

Default behavior:

- Up to 10 MB: backend upload.
- 10 MB to under 100 MB: direct S3 upload.
- 100 MB and above: multipart S3 upload.
- Above 1 GB: rejected by validation unless `UPLOAD_MAX_FILE_SIZE_BYTES` is increased.

## Request Headers

Optional correlation ID header:

```text
X-Correlation-Id: your-correlation-id
```

If it is not provided, the service generates one and includes it in structured logs.

## Initiate Upload

```http
POST /api/uploads/initiate
Content-Type: application/json
```

Request:

```json
{
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "fileName": "distributed-systems.pdf",
  "contentType": "application/pdf",
  "size": 1048576,
  "uploadedBy": "user-123",
  "idempotencyKey": "book-123-distributed-systems-v1"
}
```

Validation rules:

- `bookId` is required.
- `title` is required.
- `fileName` is required and must end with `.pdf`.
- `contentType` must be `application/pdf`.
- `size` must be positive and not exceed `UPLOAD_MAX_FILE_SIZE_BYTES`.
- `uploadedBy` is required.
- `idempotencyKey` is required.

Backend strategy response:

```json
{
  "fileId": "d8d2fd6b-9d11-4374-b353-ff9829d3471a",
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "s3Key": "d8d2fd6b-9d11-4374-b353-ff9829d3471a/distributed-systems.pdf",
  "status": "PENDING",
  "strategy": "BACKEND",
  "uploadUrl": null,
  "uploadId": null,
  "partUploadUrls": null
}
```

Direct S3 strategy response includes `uploadUrl`:

```json
{
  "fileId": "file-id",
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "s3Key": "file-id/distributed-systems.pdf",
  "status": "PENDING",
  "strategy": "DIRECT_S3",
  "uploadUrl": "https://s3-presigned-put-url",
  "uploadId": null,
  "partUploadUrls": null
}
```

Multipart strategy response includes `uploadId` and `partUploadUrls`:

```json
{
  "fileId": "file-id",
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "s3Key": "file-id/distributed-systems.pdf",
  "status": "PENDING",
  "strategy": "MULTIPART",
  "uploadUrl": null,
  "uploadId": "s3-multipart-upload-id",
  "partUploadUrls": [
    {
      "partNumber": 1,
      "uploadUrl": "https://s3-presigned-part-1-url"
    }
  ]
}
```

## Backend Upload Flow

Use this flow when `strategy` is `BACKEND`.

```http
POST /api/uploads/{fileId}/content
Content-Type: multipart/form-data
```

Form field:

```text
file=<PDF file>
```

PowerShell example:

```powershell
curl.exe -X POST `
  "http://localhost:8080/api/uploads/{fileId}/content" `
  -F "file=@C:\path\to\document.pdf;type=application/pdf"
```

Successful response:

```json
{
  "fileId": "file-id",
  "fileName": "document.pdf",
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "s3Key": "file-id/document.pdf",
  "contentType": "application/pdf",
  "size": 1048576,
  "status": "UPLOADED",
  "strategy": "BACKEND",
  "uploadedBy": "user-123",
  "idempotencyKey": "book-123-document-v1",
  "createdAt": "2026-07-15T12:00:00Z",
  "updatedAt": "2026-07-15T12:01:00Z"
}
```

## Direct Browser-to-S3 Flow

Use this flow when `strategy` is `DIRECT_S3`.

1. Call `POST /api/uploads/initiate`.
2. Upload the PDF bytes directly to the returned `uploadUrl`.
3. Call `POST /api/uploads/{fileId}/complete`.

S3 upload example:

```powershell
curl.exe -X PUT `
  "https://s3-presigned-put-url" `
  -H "Content-Type: application/pdf" `
  --data-binary "@C:\path\to\document.pdf"
```

Complete upload:

```http
POST /api/uploads/{fileId}/complete
```

Sizes are checked at three points, so a large file never loads the service:

1. The UI refuses a file over the size limit (from `GET /api/uploads/usage`, `maxFileSizeBytes`),
   or of the wrong kind, before anything is sent.
2. `initiate` refuses a declared `size` over `UPLOAD_MAX_FILE_SIZE_BYTES`.
3. Every upload link is signed for exactly the declared size (each part link for its part's size),
   so S3 answers `403` to a body of any other size and keeps none of it.

The service verifies that the S3 object exists, then checks it before it is handed on, because the
file never passed through the service:

- its size must match the `size` sent to `initiate`,
- its first bytes must match the declared type (a `.pdf` must start like a PDF, and so on), and
- when `VIRUS_SCAN_ENABLED=true`, ClamAV must find it clean.

A file that fails is deleted from S3, marked `FAILED` and answered with `422 FILE_REJECTED`. A file
that passes is marked `UPLOADED` and an upload-completed event is published. The multipart flow
runs the same checks once the parts are joined.

## Multipart Upload Flow

Use this flow when `strategy` is `MULTIPART`.

1. Call `POST /api/uploads/initiate`.
2. Split the PDF into parts using `UPLOAD_MULTIPART_PART_SIZE_BYTES`.
3. Upload each part to its matching `partUploadUrls[n].uploadUrl`.
4. Capture the `ETag` response header from each S3 part upload.
5. Call `POST /api/uploads/{fileId}/multipart/complete`.

Complete request:

```json
{
  "parts": [
    {
      "partNumber": 1,
      "eTag": "\"etag-from-s3-part-1\""
    },
    {
      "partNumber": 2,
      "eTag": "\"etag-from-s3-part-2\""
    }
  ]
}
```

The service sends the part list to S3, verifies the final object exists, marks metadata as `UPLOADED`, and publishes an upload-completed event.

## Fetch Metadata

```http
GET /api/uploads/{fileId}
```

Response:

```json
{
  "fileId": "file-id",
  "fileName": "document.pdf",
  "bookId": "book-123",
  "title": "Distributed Systems Notes",
  "s3Key": "file-id/document.pdf",
  "contentType": "application/pdf",
  "size": 1048576,
  "status": "UPLOADED",
  "strategy": "BACKEND",
  "uploadedBy": "user-123",
  "idempotencyKey": "book-123-document-v1",
  "createdAt": "2026-07-15T12:00:00Z",
  "updatedAt": "2026-07-15T12:01:00Z"
}
```

## Error Response Format

Errors are RFC 7807 problems (`application/problem+json`) with a stable `code`:

```json
{
  "type": "urn:groundly:problem:upload-limit-reached",
  "title": "Daily upload limit reached",
  "status": 429,
  "detail": "You have used all 100 uploads for today. You can upload again after midnight (UTC).",
  "instance": "/api/uploads/initiate",
  "code": "UPLOAD_LIMIT_REACHED",
  "correlationId": "4f1c…"
}
```

Common status codes:

| Status | Meaning |
| --- | --- |
| `400` | Validation failed or invalid upload request. |
| `404` | Metadata or S3 object was not found. |
| `409` | Upload state conflict, wrong upload strategy, or idempotency key conflict. |
| `422` | `FILE_REJECTED`: the file is not the kind or size that was declared, or the virus scanner flagged it. Nothing was kept. |
| `429` | `UPLOAD_LIMIT_REACHED` or `STORAGE_LIMIT_REACHED`: the person reached a usage limit. `TOO_MANY_UPLOADS` or `TOO_MANY_IMPORTS`: too many in a short time, with `Retry-After`. `detail` says what to do. |
| `500` | Unexpected server error. |
| `503` | `VIRUS_SCAN_UNAVAILABLE`: scanning is on but ClamAV could not be reached or gave no verdict. Try again later. |

## Usage limits

When login is on, each person may start `UPLOAD_DAILY_LIMIT` uploads a day and keep
`STORAGE_LIMIT_BYTES` of documents. `/api/uploads/initiate` checks both before anything is saved.
The day's count comes from this service's own records. Storage comes from the processing
service's `GET /documents/usage`, asked with the person's own token, because it knows when a
document is deleted. If the processing service can't be reached, only the daily count is checked.

`GET /api/uploads/usage`:

```json
{
  "uploadsToday": 3,
  "uploadLimit": 100,
  "storageBytes": 52428800,
  "storageLimitBytes": 1073741824,
  "resetsAt": "2027-01-01T00:00:00Z",
  "maxFileSizeBytes": 1048576000
}
```

`maxFileSizeBytes` is the largest single file, the same for everyone, so the UI can refuse a larger
file before sending it.

A limit of `0` means the caller has none. Admins and services have no limits.

On top of the daily count, a short-term limit stops a flood: each person may start
`UPLOAD_BURST_LIMIT` uploads (default 20) and `IMPORT_BURST_LIMIT` link imports (default 5) per
`USAGE_BURST_WINDOW` (default one minute). Past it the answer is `429 TOO_MANY_UPLOADS` or
`429 TOO_MANY_IMPORTS` with a `Retry-After` header in seconds. A link import is checked against the
daily count and its short-term limit before anything is downloaded. These counts are kept in
memory, so with several instances each one counts on its own.

## Virus scan

Off by default, so the service runs without ClamAV. With `VIRUS_SCAN_ENABLED=true` every file is
streamed to clamd's `INSTREAM` command before it is kept: small files as they arrive, files sent
straight to S3 when `complete` is called. An infected file is never stored (or is deleted from S3)
and gets `422 FILE_REJECTED`. If clamd is down the upload fails with `503` rather than skipping the
scan.

Locally, start the scanner with the platform's `scan` profile:

```bash
VIRUS_SCAN_ENABLED=true docker compose --profile scan up -d
```

The first start downloads the virus signatures, which takes a few minutes. clamd must accept files
as large as `UPLOAD_MAX_FILE_SIZE_BYTES`, so raise its `StreamMaxLength`, `MaxFileSize` and
`MaxScanSize` to match (the compose file sets 1024M). In the cloud run clamd as its own service next
to this one and keep its signatures up to date with `freshclam`.

## Idempotency Behavior

`POST /api/uploads/initiate` requires `idempotencyKey`.

If the same key is sent again with the same metadata, the service returns the existing upload record and reusable presigned upload information.

If the same key is sent with different metadata, the service returns `409 Conflict`.

This prevents accidental duplicate upload records during client retries.

## Upload event

After a backend, direct S3 or multipart upload completes, the service sends this message to
`DOCUMENT_UPLOADED_QUEUE_URL`. It retries up to 3 times if SQS is briefly unavailable, and the
upload is only marked `UPLOADED` once the message is sent.

```json
{
  "documentId": "d8d2fd6b-9d11-4374-b353-ff9829d3471a",
  "fileName": "distributed-systems.pdf",
  "contentType": "application/pdf",
  "sizeBytes": 1048576,
  "s3Bucket": "documents",
  "s3Key": "d8d2fd6b-9d11-4374-b353-ff9829d3471a/distributed-systems.pdf",
  "checksum": "<sha-256 hex>",
  "language": "en",
  "uploadedAt": "2026-07-15T12:01:00Z"
}
```

If the queue URL ends in `.fifo`, the message group id and deduplication id are both the
`fileId`.

## Logging

Logs go to stdout with the correlation id of each request. In AWS the container platform ships
them to CloudWatch (for example the `awslogs` driver on ECS), so the service needs no log
permissions of its own.

Send your own correlation ID with:

```text
X-Correlation-Id: your-request-id
```

Every controller and service call is timed, slow calls are logged as warnings, and upload
start, complete and multipart complete are written as audit lines with the user and outcome.

## Tracing and metrics

- **Traces:** spans go over OTLP when `TRACING_EXPORT_ENABLED=true`, to
  `OTLP_TRACING_ENDPOINT` (default `http://localhost:4318/v1/traces`).
  `TRACING_SAMPLING_PROBABILITY` (default `1.0`) sets the share of requests traced.
- **What is traced:** calls to other services carry the trace on. Health checks, metric scrapes
  and login checks are left out.
- **Logs:** each log line shows `[traceId-spanId]`.
- **Metrics:** Prometheus metrics are at `/actuator/prometheus`, with a latency histogram for
  every endpoint.

The platform repo runs Jaeger, Prometheus and a Grafana dashboard with
`docker compose --profile observability up -d`.

## Troubleshooting

| What you see | What to check |
| --- | --- |
| `Unable to load credentials from any of the providers` at startup or on upload | Set `AWS_ACCESS_KEY_ID=test` and `AWS_SECRET_ACCESS_KEY=test` for LocalStack, or configure real AWS credentials |
| `app.document-processing.queue-url must be set when the publisher is sqs` | Set `DOCUMENT_UPLOADED_QUEUE_URL`, or use `DOCUMENT_PROCESSING_PUBLISHER=logging` |
| `QueueDoesNotExist` or `NoSuchBucket` | LocalStack's init script did not run. Check `docker compose logs localstack` for `created queue document-uploaded`. On Windows, make sure `localstack/init/ready.d/init-aws.sh` has LF line endings |
| Browser upload fails with a CORS error | Add the UI's origin to `CORS_ALLOWED_ORIGINS`. For direct S3 uploads, the bucket's CORS rules come from the LocalStack init script |
| Presigned URL points at `localstack:4566` and the browser can't open it | Set `AWS_S3_PUBLIC_ENDPOINT=http://localhost:4566` |
| `Connection refused` to `localhost:9200` | OpenSearch is not running or not healthy yet: `docker compose ps opensearch` |
| `409 Conflict` on initiate | The same `idempotencyKey` was used with different file details. Use a new key |
| `Port 8080 already in use` | Stop whatever uses the port or set `SERVER_PORT` |
| OpenSearch container keeps restarting | Give Docker at least 4 GB of memory. On Linux, run `sudo sysctl -w vm.max_map_count=262144` |
| `port is already allocated` from `docker compose up` | Another stack (the parent's, or another service's) already uses 4566 or 9200. Stop it with `docker compose down` in that folder |
| `401` on every call | Login is on and the token is missing, expired (15 minutes by default) or from another issuer. Sign in again, and check that `SECURITY_JWT_ISSUER_URI` and `SECURITY_JWT_AUDIENCE` match `AUTH_ISSUER` and `AUTH_AUDIENCE` on the auth service |

## Higher environments

Run with `SPRING_PROFILES_ACTIVE` set to `dev`, `sit`, `uat` or `prod`. Each starts from the `cloud` profile, which has no local defaults, and then reads its settings file from S3 (see `config/s3` in the platform repo). The `cloud` profile has no local defaults, so startup
fails if a required value is missing.

```text
SPRING_PROFILES_ACTIVE=prod   # or dev, sit, uat
AWS_REGION=us-east-1
AWS_S3_BUCKET=documents-prod
OPENSEARCH_URIS=https://opensearch-prod.example.com
OPENSEARCH_USERNAME=<from a secret>
OPENSEARCH_PASSWORD=<from a secret>
DOCUMENT_PROCESSING_PUBLISHER=sqs
DOCUMENT_UPLOADED_QUEUE_URL=https://sqs.us-east-1.amazonaws.com/<account-id>/document-uploaded
CORS_ALLOWED_ORIGINS=https://your-ui.example.com
```

- Leave `AWS_S3_ENDPOINT`, `AWS_S3_PUBLIC_ENDPOINT` and `AWS_SQS_ENDPOINT` unset so the AWS SDK
  uses the real endpoints, and keep `AWS_S3_PATH_STYLE_ACCESS_ENABLED=false`.
- Give the service credentials through an IAM role (ECS task role, EKS IRSA or an EC2 instance
  profile), never through access keys in variables.
- IAM permissions it needs are listed under [Required configuration](#required-configuration).
- Give the queue a dead-letter queue. The processing service is the consumer, so its
  visibility timeout should be longer than one document's processing time.
- The service creates the OpenSearch `files` index on startup if it is missing.
- Use private networking and TLS for OpenSearch.
- **Login:** on by default in dev, sit, uat and prod. Set `SECURITY_JWT_ISSUER_URI` (and
  `SECURITY_JWT_JWK_SET_URI` if the issuer address is not reachable from here) to
  `groundly-auth-service`. Turn it off with `SECURITY_JWT_ENABLED=false` only inside a private
  network.

## Out of scope

This service does not extract text, parse or chunk PDFs, create embeddings, write vectors or call
an LLM. Those steps run in `groundly-document-processing-service`, `groundly-embedding-service` and
`groundly-query-service`, triggered by the upload event.
