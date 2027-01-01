package com.suraj.groundly.upload.importer;

import java.net.URI;

/** The address to download for a link, and what kind of link it was. */
public record ResolvedLink(URI downloadUri, LinkSource source) {}
