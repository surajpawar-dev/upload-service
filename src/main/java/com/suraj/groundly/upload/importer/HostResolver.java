package com.suraj.groundly.upload.importer;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Looks up a host name's addresses. An interface so tests can answer without DNS. */
@FunctionalInterface
public interface HostResolver {

    InetAddress[] resolve(String host) throws UnknownHostException;
}
