package com.suraj.groundly.upload.importer;

import com.suraj.groundly.upload.common.enums.SupportedFileType;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Decides what an imported file is called and which type it is, from the site's content type, the
 * file name it gave and the first bytes of the file.
 */
@Component
public class ImportedFileNamer {

    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int TITLE_SCAN_CHARS = 65_536;
    private static final String PDF_SIGNATURE = "%PDF-";
    private static final Pattern HTML_TITLE =
            Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HTML_START =
            Pattern.compile("^\\s*(<!doctype html|<html)", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSAFE_NAME_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final String XHTML = "application/xhtml+xml";
    private static final String FALLBACK_NAME = "imported";

    /** The name, stored content type and title for a fetched file. */
    public record NamedFile(
            String fileName, String contentType, String title, SupportedFileType type) {}

    public NamedFile name(FetchedFile file, String requestedTitle) {
        String candidate =
                Optional.ofNullable(file.dispositionName())
                        .map(ImportedFileNamer::clean)
                        .filter(name -> !name.isBlank())
                        .orElseGet(() -> lastPathSegment(file.finalUri()));
        SupportedFileType type =
                detectType(file, candidate)
                        .orElseThrow(() -> LinkImportException.failed(ImportMessages.UNSUPPORTED));
        String pageTitle = type == SupportedFileType.HTML ? htmlTitle(file.content()) : null;
        String title =
                firstNonBlank(
                        requestedTitle,
                        pageTitle,
                        stripExtension(candidate),
                        file.finalUri().getHost());
        String fileName =
                candidate != null && type.hasExtension(candidate)
                        ? candidate
                        : slug(
                                        firstNonBlank(
                                                pageTitle,
                                                stripExtension(candidate),
                                                file.finalUri().getHost()))
                                + type.primaryExtension();
        return new NamedFile(
                limit(fileName, MAX_NAME_LENGTH),
                type.primaryContentType(),
                limit(title, MAX_TITLE_LENGTH),
                type);
    }

    private static Optional<SupportedFileType> detectType(FetchedFile file, String candidate) {
        Optional<SupportedFileType> byName = SupportedFileType.byExtension(candidate);
        String contentType =
                Optional.ofNullable(file.contentType()).orElse("").toLowerCase(Locale.ROOT);
        if (contentType.startsWith(XHTML)) {
            return Optional.of(SupportedFileType.HTML);
        }
        Optional<SupportedFileType> byType = SupportedFileType.byContentType(contentType);
        if (byType.isPresent()) {
            // Plain text named .md is Markdown; otherwise the site's content type decides.
            if (byType.get() == SupportedFileType.TEXT
                    && byName.filter(SupportedFileType.MARKDOWN::equals).isPresent()) {
                return byName;
            }
            return byType;
        }
        if (byName.isPresent()) {
            return byName;
        }
        String head =
                new String(
                        file.content(),
                        0,
                        Math.min(file.content().length, SupportedFileType.SNIFF_BYTES),
                        StandardCharsets.ISO_8859_1);
        if (head.startsWith(PDF_SIGNATURE)) {
            return Optional.of(SupportedFileType.PDF);
        }
        if (HTML_START.matcher(head).find()) {
            return Optional.of(SupportedFileType.HTML);
        }
        return Optional.empty();
    }

    static String htmlTitle(byte[] content) {
        String text =
                new String(
                        content,
                        0,
                        Math.min(content.length, TITLE_SCAN_CHARS),
                        StandardCharsets.UTF_8);
        Matcher matcher = HTML_TITLE.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String title =
                SPACES.matcher(HtmlUtils.htmlUnescape(matcher.group(1))).replaceAll(" ").trim();
        return title.isEmpty() ? null : title;
    }

    private static String lastPathSegment(URI uri) {
        String path = uri.getRawPath();
        if (path == null || path.isEmpty() || path.endsWith("/")) {
            return null;
        }
        String segment = path.substring(path.lastIndexOf('/') + 1);
        String decoded = clean(URLDecoder.decode(segment, StandardCharsets.UTF_8));
        return decoded.isBlank() ? null : decoded;
    }

    private static String clean(String name) {
        return UNSAFE_NAME_CHARS.matcher(name).replaceAll(" ").trim();
    }

    private static String slug(String text) {
        String cleaned = clean(text == null ? FALLBACK_NAME : text);
        return cleaned.isBlank() ? FALLBACK_NAME : SPACES.matcher(cleaned).replaceAll(" ");
    }

    private static String stripExtension(String name) {
        if (name == null) {
            return null;
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return FALLBACK_NAME;
    }

    private static String limit(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int dot = value.lastIndexOf('.');
        String extension = dot > 0 && value.length() - dot <= 10 ? value.substring(dot) : "";
        return value.substring(0, max - extension.length()).trim() + extension;
    }
}
