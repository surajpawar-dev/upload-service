package com.suraj.groundly.upload.infrastructure.scan;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sends a file to the ClamAV daemon over TCP with its INSTREAM command: the file goes in pieces,
 * each after its length as four bytes, then a zero length, and clamd answers with one line.
 */
@Component
@ConditionalOnProperty(prefix = VirusScanProperties.PREFIX, name = "enabled", havingValue = "true")
public class ClamAvScanner implements VirusScanner {

    static final String COMMAND = "zINSTREAM\0";
    private static final String CLEAN_REPLY = "stream: OK";
    private static final String FOUND_SUFFIX = " FOUND";
    private static final String REPLY_PREFIX = "stream: ";
    private static final String UNREACHABLE = "The virus scanner could not be reached";
    private static final String NO_VERDICT = "The virus scanner gave no verdict";
    private static final int LENGTH_BYTES = 4;
    private static final int MAX_REPLY_BYTES = 1024;

    private static final Logger log = LoggerFactory.getLogger(ClamAvScanner.class);

    private final VirusScanProperties properties;

    public ClamAvScanner(VirusScanProperties properties) {
        this.properties = properties;
    }

    @Override
    public ScanVerdict scan(InputStream content) {
        String reply;
        try (Socket socket = new Socket()) {
            socket.connect(
                    new InetSocketAddress(properties.getHost(), properties.getPort()),
                    (int) properties.getConnectTimeout().toMillis());
            socket.setSoTimeout((int) properties.getReadTimeout().toMillis());
            OutputStream out = socket.getOutputStream();
            out.write(COMMAND.getBytes(StandardCharsets.US_ASCII));
            sendContent(content, out);
            out.flush();
            reply = readReply(socket.getInputStream());
        } catch (IOException ex) {
            throw new VirusScanUnavailableException(UNREACHABLE, ex);
        }
        return verdictOf(reply);
    }

    private void sendContent(InputStream content, OutputStream out) throws IOException {
        byte[] buffer = new byte[properties.getChunkBytes()];
        int read;
        while ((read = content.read(buffer)) > 0) {
            out.write(ByteBuffer.allocate(LENGTH_BYTES).putInt(read).array());
            out.write(buffer, 0, read);
        }
        out.write(new byte[LENGTH_BYTES]);
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        int next;
        while ((next = in.read()) > 0 && reply.size() < MAX_REPLY_BYTES) {
            reply.write(next);
        }
        return reply.toString(StandardCharsets.US_ASCII).trim();
    }

    static ScanVerdict verdictOf(String reply) {
        if (CLEAN_REPLY.equals(reply)) {
            return ScanVerdict.CLEAN;
        }
        if (reply.startsWith(REPLY_PREFIX) && reply.endsWith(FOUND_SUFFIX)) {
            return ScanVerdict.infected(
                    reply.substring(REPLY_PREFIX.length(), reply.length() - FOUND_SUFFIX.length()));
        }
        // Covers "INSTREAM size limit exceeded. ERROR" and anything else clamd may say.
        log.warn("Virus scanner answered {}", reply);
        throw new VirusScanUnavailableException(NO_VERDICT + ": " + reply);
    }
}
