package com.suraj.groundly.upload.importer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Turns what people paste into an address that downloads the file. Google Drive share links and
 * Google Docs or Slides links become their download or export address; any other link is used as it
 * is.
 */
@Component
public class LinkResolver {

    private static final String DRIVE_HOST = "drive.google.com";
    private static final String DOCS_HOST = "docs.google.com";
    private static final Pattern DRIVE_FILE_PATH = Pattern.compile("^/file/d/([\\w-]{10,})");
    private static final Pattern ID_PARAM = Pattern.compile("(?:^|&)id=([\\w-]{10,})");
    private static final Pattern DOCS_PATH =
            Pattern.compile("^/(document|presentation|spreadsheets)/d/([\\w-]{10,})");
    private static final String DRIVE_DOWNLOAD =
            "https://drive.google.com/uc?export=download&id=%s";
    private static final String DOC_EXPORT =
            "https://docs.google.com/document/d/%s/export?format=docx";
    private static final String SLIDES_EXPORT =
            "https://docs.google.com/presentation/d/%s/export/pdf";

    public ResolvedLink resolve(String link) {
        URI uri = parse(link);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        String path = Optional.ofNullable(uri.getPath()).orElse("");
        if (DRIVE_HOST.equals(host)) {
            return driveFileId(path, uri.getRawQuery())
                    .map(
                            id ->
                                    new ResolvedLink(
                                            URI.create(DRIVE_DOWNLOAD.formatted(id)),
                                            LinkSource.GOOGLE_DRIVE))
                    .orElse(new ResolvedLink(uri, LinkSource.WEB));
        }
        if (DOCS_HOST.equals(host)) {
            Matcher docs = DOCS_PATH.matcher(path);
            if (docs.find()) {
                String id = docs.group(2);
                return switch (docs.group(1)) {
                    case "document" ->
                            new ResolvedLink(
                                    URI.create(DOC_EXPORT.formatted(id)), LinkSource.GOOGLE_DOCS);
                    case "presentation" ->
                            new ResolvedLink(
                                    URI.create(SLIDES_EXPORT.formatted(id)),
                                    LinkSource.GOOGLE_DOCS);
                    default ->
                            throw LinkImportException.notAllowed(ImportMessages.SHEETS_UNSUPPORTED);
                };
            }
        }
        return new ResolvedLink(uri, LinkSource.WEB);
    }

    private static Optional<String> driveFileId(String path, String query) {
        Matcher file = DRIVE_FILE_PATH.matcher(path);
        if (file.find()) {
            return Optional.of(file.group(1));
        }
        if (query != null) {
            Matcher param = ID_PARAM.matcher(query);
            if (param.find()) {
                return Optional.of(param.group(1));
            }
        }
        return Optional.empty();
    }

    static URI parse(String link) {
        try {
            URI uri = new URI(link.trim());
            String scheme = uri.getScheme();
            if (scheme == null
                    || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    || uri.getHost() == null
                    || uri.getRawUserInfo() != null) {
                throw LinkImportException.notAllowed(ImportMessages.BAD_LINK);
            }
            return uri;
        } catch (URISyntaxException ex) {
            throw LinkImportException.notAllowed(ImportMessages.BAD_LINK);
        }
    }
}
