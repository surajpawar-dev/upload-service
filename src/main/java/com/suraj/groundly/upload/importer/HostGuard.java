package com.suraj.groundly.upload.importer;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.springframework.stereotype.Component;

/**
 * Stops links from reaching private networks. Every address a host name resolves to must be a
 * public one, so a link cannot be used to read cloud metadata or internal services. Each redirect
 * is checked again.
 */
@Component
public class HostGuard {

    private static final int CGNAT_FIRST = 100;
    private static final int CGNAT_SECOND_MIN = 64;
    private static final int CGNAT_SECOND_MAX = 127;
    private static final int UNIQUE_LOCAL_MASK = 0xfe;
    private static final int UNIQUE_LOCAL_PREFIX = 0xfc;
    private static final int BYTE_MASK = 0xff;

    private final LinkImportProperties properties;
    private final HostResolver resolver;

    public HostGuard(LinkImportProperties properties, HostResolver resolver) {
        this.properties = properties;
        this.resolver = resolver;
    }

    public void check(URI uri) {
        if (properties.isAllowPrivateHosts()) {
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(uri.getHost());
        } catch (UnknownHostException ex) {
            throw LinkImportException.notAllowed(ImportMessages.UNKNOWN_HOST);
        }
        if (addresses.length == 0 || Arrays.stream(addresses).anyMatch(HostGuard::isInternal)) {
            throw LinkImportException.notAllowed(ImportMessages.PRIVATE_HOST);
        }
    }

    static boolean isInternal(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = bytes[0] & BYTE_MASK;
            int second = bytes[1] & BYTE_MASK;
            return first == 0
                    || (first == CGNAT_FIRST
                            && second >= CGNAT_SECOND_MIN
                            && second <= CGNAT_SECOND_MAX);
        }
        if (address instanceof Inet6Address) {
            return (bytes[0] & UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL_PREFIX || isMappedInternal(bytes);
        }
        return false;
    }

    private static boolean isMappedInternal(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        if ((bytes[10] & BYTE_MASK) != BYTE_MASK || (bytes[11] & BYTE_MASK) != BYTE_MASK) {
            return false;
        }
        try {
            return isInternal(InetAddress.getByAddress(Arrays.copyOfRange(bytes, 12, 16)));
        } catch (UnknownHostException ex) {
            return true;
        }
    }
}
