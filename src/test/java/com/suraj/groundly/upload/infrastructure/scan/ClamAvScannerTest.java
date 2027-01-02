package com.suraj.groundly.upload.infrastructure.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ClamAvScannerTest {

    private static final byte[] FILE =
            "%PDF-1.7 a small test file".getBytes(StandardCharsets.UTF_8);

    private ServerSocket server;
    private VirusScanProperties properties;

    @BeforeEach
    void setUp() throws IOException {
        server = new ServerSocket(0);
        properties = new VirusScanProperties();
        properties.setEnabled(true);
        properties.setHost("127.0.0.1");
        properties.setPort(server.getLocalPort());
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setReadTimeout(Duration.ofSeconds(5));
        properties.setChunkBytes(1024);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    @Test
    void aCleanReplyMeansClean() throws Exception {
        CompletableFuture<byte[]> received = answer("stream: OK");

        ScanVerdict verdict = new ClamAvScanner(properties).scan(new ByteArrayInputStream(FILE));

        assertThat(verdict.clean()).isTrue();
        assertThat(received.get(5, TimeUnit.SECONDS)).isEqualTo(FILE);
    }

    @Test
    void aFoundReplyNamesTheThreat() {
        answer("stream: Eicar-Test-Signature FOUND");

        ScanVerdict verdict = new ClamAvScanner(properties).scan(new ByteArrayInputStream(FILE));

        assertThat(verdict.clean()).isFalse();
        assertThat(verdict.threat()).isEqualTo("Eicar-Test-Signature");
    }

    @Test
    void aFileLargerThanOnePieceIsSentWhole() throws Exception {
        byte[] large = new byte[5_000];
        for (int i = 0; i < large.length; i++) {
            large[i] = (byte) i;
        }
        CompletableFuture<byte[]> received = answer("stream: OK");

        new ClamAvScanner(properties).scan(new ByteArrayInputStream(large));

        assertThat(received.get(5, TimeUnit.SECONDS)).isEqualTo(large);
    }

    @Test
    void anErrorReplyMeansTheScanDidNotHappen() {
        answer("INSTREAM size limit exceeded. ERROR");
        ClamAvScanner scanner = new ClamAvScanner(properties);
        ByteArrayInputStream content = new ByteArrayInputStream(FILE);

        assertThatThrownBy(() -> scanner.scan(content))
                .isInstanceOf(VirusScanUnavailableException.class);
    }

    @Test
    void aScannerThatIsNotRunningIsReported() throws IOException {
        server.close();
        ClamAvScanner scanner = new ClamAvScanner(properties);
        ByteArrayInputStream content = new ByteArrayInputStream(FILE);

        assertThatThrownBy(() -> scanner.scan(content))
                .isInstanceOf(VirusScanUnavailableException.class);
    }

    @Test
    void repliesAreReadTheWayClamdWritesThem() {
        assertThat(ClamAvScanner.verdictOf("stream: OK").clean()).isTrue();
        assertThat(ClamAvScanner.verdictOf("stream: Win.Test.EICAR_HDB-1 FOUND").threat())
                .isEqualTo("Win.Test.EICAR_HDB-1");
        assertThatThrownBy(() -> ClamAvScanner.verdictOf(""))
                .isInstanceOf(VirusScanUnavailableException.class);
    }

    @Test
    void theDisabledScannerPassesEverything() {
        assertThat(new DisabledVirusScanner().scan(new ByteArrayInputStream(FILE)).clean())
                .isTrue();
    }

    /** Plays clamd once: reads the command and the pieces, then sends the reply with a NUL. */
    private CompletableFuture<byte[]> answer(String reply) {
        return CompletableFuture.supplyAsync(
                () -> {
                    try (Socket client = server.accept()) {
                        DataInputStream in = new DataInputStream(client.getInputStream());
                        byte[] command = new byte[ClamAvScanner.COMMAND.length()];
                        in.readFully(command);
                        assertThat(new String(command, StandardCharsets.US_ASCII))
                                .isEqualTo(ClamAvScanner.COMMAND);
                        ByteArrayOutputStream body = new ByteArrayOutputStream();
                        int length;
                        while ((length = in.readInt()) > 0) {
                            body.write(in.readNBytes(length));
                        }
                        client.getOutputStream()
                                .write((reply + "\0").getBytes(StandardCharsets.US_ASCII));
                        client.getOutputStream().flush();
                        return body.toByteArray();
                    } catch (IOException ex) {
                        throw new IllegalStateException(ex);
                    }
                });
    }
}
