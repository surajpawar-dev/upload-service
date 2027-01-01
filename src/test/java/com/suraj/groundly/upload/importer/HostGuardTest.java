package com.suraj.groundly.upload.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HostGuardTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "127.0.0.1",
                "10.1.2.3",
                "172.16.0.9",
                "192.168.1.1",
                "169.254.169.254",
                "100.64.0.1",
                "0.0.0.0",
                "::1",
                "fd00::1",
                "fe80::1",
                "::ffff:10.0.0.1"
            })
    void internalAddressesAreSpotted(String address) throws UnknownHostException {
        assertThat(HostGuard.isInternal(InetAddress.getByName(address))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"93.184.216.34", "8.8.8.8", "2606:4700:4700::1111"})
    void publicAddressesPass(String address) throws UnknownHostException {
        assertThat(HostGuard.isInternal(InetAddress.getByName(address))).isFalse();
    }

    @Test
    void aHostThatResolvesToAPrivateAddressIsRefused() {
        HostGuard guard =
                new HostGuard(
                        new LinkImportProperties(),
                        host -> new InetAddress[] {InetAddress.getByName("10.0.0.5")});
        assertThatThrownBy(() -> guard.check(URI.create("https://intranet.example.com/")))
                .isInstanceOf(LinkImportException.class)
                .hasMessageContaining("private");
    }

    @Test
    void anUnknownHostIsRefusedPlainly() {
        HostGuard guard =
                new HostGuard(
                        new LinkImportProperties(),
                        host -> {
                            throw new UnknownHostException(host);
                        });
        assertThatThrownBy(() -> guard.check(URI.create("https://nope.invalid/")))
                .hasMessageContaining("could not be found");
    }

    @Test
    void privateHostsCanBeAllowedForLocalWork() {
        LinkImportProperties properties = new LinkImportProperties();
        properties.setAllowPrivateHosts(true);
        HostGuard guard =
                new HostGuard(
                        properties, host -> new InetAddress[] {InetAddress.getByName("127.0.0.1")});
        assertThatCode(() -> guard.check(URI.create("http://localhost:8080/")))
                .doesNotThrowAnyException();
    }
}
