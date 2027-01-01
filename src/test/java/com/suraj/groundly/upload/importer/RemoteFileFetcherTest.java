package com.suraj.groundly.upload.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RemoteFileFetcherTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/doc",
                exchange -> {
                    byte[] body = "%PDF-1.7 hello".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/pdf");
                    exchange.getResponseHeaders()
                            .add(
                                    "Content-Disposition",
                                    "attachment; filename*=UTF-8''Team%20guide.pdf");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        server.createContext(
                "/moved",
                exchange -> {
                    exchange.getResponseHeaders().add("Location", "/doc");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        server.createContext(
                "/loop",
                exchange -> {
                    exchange.getResponseHeaders().add("Location", "/loop");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        server.createContext(
                "/signin",
                exchange -> {
                    exchange.getResponseHeaders()
                            .add("Location", "https://accounts.google.com/ServiceLogin");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        server.createContext(
                "/big",
                exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(new byte[4096]);
                    }
                });
        server.createContext(
                "/missing",
                exchange -> {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private RemoteFileFetcher fetcher(boolean allowPrivate) {
        LinkImportProperties properties = new LinkImportProperties();
        properties.setAllowPrivateHosts(allowPrivate);
        return new RemoteFileFetcher(
                properties, new HostGuard(properties, new SystemHostResolver()));
    }

    @Test
    void downloadsAFileAndReadsItsName() {
        FetchedFile file = fetcher(true).fetch(URI.create(base + "/moved"), 1024);
        assertThat(new String(file.content(), StandardCharsets.UTF_8)).startsWith("%PDF-");
        assertThat(file.contentType()).isEqualTo("application/pdf");
        assertThat(file.dispositionName()).isEqualTo("Team guide.pdf");
        assertThat(file.finalUri().getPath()).isEqualTo("/doc");
    }

    @Test
    void refusesLocalAddressesByDefault() {
        assertThatThrownBy(() -> fetcher(false).fetch(URI.create(base + "/doc"), 1024))
                .isInstanceOf(LinkImportException.class)
                .hasMessageContaining("private");
    }

    @Test
    void stopsAtTheSizeLimit() {
        assertThatThrownBy(() -> fetcher(true).fetch(URI.create(base + "/big"), 1000))
                .hasMessageContaining("larger than");
    }

    @Test
    void stopsEndlessRedirects() {
        assertThatThrownBy(() -> fetcher(true).fetch(URI.create(base + "/loop"), 1000))
                .hasMessageContaining("redirects too many times");
    }

    @Test
    void explainsAGoogleFileThatIsNotShared() {
        assertThatThrownBy(() -> fetcher(true).fetch(URI.create(base + "/signin"), 1000))
                .hasMessageContaining("Anyone with the link");
    }

    @Test
    void reportsTheSitesStatus() {
        assertThatThrownBy(() -> fetcher(true).fetch(URI.create(base + "/missing"), 1000))
                .hasMessageContaining("404");
    }

    @Test
    void readsBothKindsOfFileNameHeader() {
        assertThat(RemoteFileFetcher.dispositionName("inline; filename=\"notes.md\""))
                .contains("notes.md");
        assertThat(RemoteFileFetcher.dispositionName("inline")).isEmpty();
        assertThat(RemoteFileFetcher.dispositionName(null)).isEmpty();
    }
}
