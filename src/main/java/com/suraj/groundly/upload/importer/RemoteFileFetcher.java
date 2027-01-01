package com.suraj.groundly.upload.importer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * Downloads a link with a size cap and a time limit. Redirects are followed by hand so each new
 * address goes through the host check, and a redirect to Google's sign-in page is reported as a
 * file that is not shared.
 */
@Component
public class RemoteFileFetcher {

    private static final int BUFFER_BYTES = 8192;
    private static final int MIN_REDIRECT = 300;
    private static final int MAX_REDIRECT = 399;
    private static final int MIN_OK = 200;
    private static final int MAX_OK = 299;
    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final String GOOGLE_SIGN_IN_HOST = "accounts.google.com";
    private static final String ACCEPT =
            "application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document,"
                    + "text/html;q=0.9,text/plain;q=0.8,text/markdown;q=0.8,*/*;q=0.5";
    private static final Pattern FILENAME_STAR =
            Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)");
    private static final Pattern FILENAME = Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?");

    private final LinkImportProperties properties;
    private final HostGuard hostGuard;
    private final HttpClient client;

    public RemoteFileFetcher(LinkImportProperties properties, HostGuard hostGuard) {
        this.properties = properties;
        this.hostGuard = hostGuard;
        this.client =
                HttpClient.newBuilder()
                        .connectTimeout(properties.getConnectTimeout())
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
    }

    public FetchedFile fetch(URI start, long maxBytes) {
        URI current = start;
        for (int hop = 0; hop <= properties.getMaxRedirects(); hop++) {
            hostGuard.check(current);
            HttpResponse<InputStream> response = send(current);
            int status = response.statusCode();
            if (status >= MIN_REDIRECT && status <= MAX_REDIRECT) {
                close(response);
                current = nextLocation(current, response);
                continue;
            }
            if (status < MIN_OK || status > MAX_OK) {
                close(response);
                throw LinkImportException.failed(ImportMessages.STATUS.formatted(status));
            }
            byte[] body = read(response, maxBytes);
            HttpHeaders headers = new HttpHeaders();
            response.headers().map().forEach(headers::addAll);
            return new FetchedFile(
                    body,
                    headers.getFirst(HttpHeaders.CONTENT_TYPE),
                    dispositionName(headers.getFirst(HttpHeaders.CONTENT_DISPOSITION)).orElse(null),
                    current);
        }
        throw LinkImportException.failed(ImportMessages.TOO_MANY_REDIRECTS);
    }

    private URI nextLocation(URI current, HttpResponse<InputStream> response) {
        String location =
                response.headers()
                        .firstValue(HttpHeaders.LOCATION)
                        .orElseThrow(() -> LinkImportException.failed(ImportMessages.UNREACHABLE));
        URI next = LinkResolver.parse(current.resolve(location.trim()).toString());
        if (GOOGLE_SIGN_IN_HOST.equalsIgnoreCase(next.getHost())) {
            throw LinkImportException.failed(ImportMessages.NOT_SHARED);
        }
        return next;
    }

    private HttpResponse<InputStream> send(URI uri) {
        HttpRequest request =
                HttpRequest.newBuilder(uri)
                        .timeout(properties.getReadTimeout())
                        .header(HttpHeaders.USER_AGENT, properties.getUserAgent())
                        .header(HttpHeaders.ACCEPT, ACCEPT)
                        .GET()
                        .build();
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException ex) {
            throw LinkImportException.failed(ImportMessages.TIMED_OUT);
        } catch (IOException ex) {
            throw LinkImportException.failed(ImportMessages.UNREACHABLE);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw LinkImportException.failed(ImportMessages.UNREACHABLE);
        }
    }

    private static byte[] read(HttpResponse<InputStream> response, long maxBytes) {
        long declared = response.headers().firstValueAsLong(HttpHeaders.CONTENT_LENGTH).orElse(-1);
        if (declared > maxBytes) {
            close(response);
            throw tooLarge(maxBytes);
        }
        try (InputStream in = response.body()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER_BYTES];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw tooLarge(maxBytes);
                }
                out.write(buffer, 0, read);
            }
            if (total == 0) {
                throw LinkImportException.failed(ImportMessages.EMPTY);
            }
            return out.toByteArray();
        } catch (HttpTimeoutException ex) {
            throw LinkImportException.failed(ImportMessages.TIMED_OUT);
        } catch (IOException ex) {
            throw LinkImportException.failed(ImportMessages.UNREACHABLE);
        }
    }

    private static LinkImportException tooLarge(long maxBytes) {
        return LinkImportException.failed(
                ImportMessages.TOO_LARGE.formatted(Math.max(1, maxBytes / BYTES_PER_MB)));
    }

    static Optional<String> dispositionName(String disposition) {
        if (disposition == null) {
            return Optional.empty();
        }
        Matcher star = FILENAME_STAR.matcher(disposition);
        if (star.find()) {
            return Optional.of(URLDecoder.decode(star.group(1).trim(), StandardCharsets.UTF_8));
        }
        Matcher plain = FILENAME.matcher(disposition);
        return plain.find() ? Optional.of(plain.group(1).trim()) : Optional.empty();
    }

    private static void close(HttpResponse<InputStream> response) {
        try {
            response.body().close();
        } catch (IOException ignored) {
            // Nothing more to read from this response.
        }
    }
}
