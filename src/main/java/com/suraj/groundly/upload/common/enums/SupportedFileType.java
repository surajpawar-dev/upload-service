package com.suraj.groundly.upload.common.enums;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * File types that can be uploaded. A file is accepted only when its extension and its content type
 * name the same type, and a file sent through the backend must also start the way that type does.
 */
public enum SupportedFileType {
    PDF(List.of("application/pdf"), List.of(".pdf"), "%PDF-"),
    DOCX(
            List.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            List.of(".docx"),
            "PK\u0003\u0004"),
    TEXT(List.of("text/plain"), List.of(".txt"), null),
    MARKDOWN(
            List.of("text/markdown", "text/x-markdown", "text/plain"),
            List.of(".md", ".markdown"),
            null),
    HTML(List.of("text/html"), List.of(".html", ".htm"), null);

    /** How many leading bytes are checked to decide whether a file is text. */
    public static final int SNIFF_BYTES = 512;

    private static final char PARAMETER_SEPARATOR = ';';

    private final List<String> contentTypes;
    private final List<String> extensions;
    private final byte[] signature;

    SupportedFileType(List<String> contentTypes, List<String> extensions, String signature) {
        this.contentTypes = contentTypes;
        this.extensions = extensions;
        this.signature = signature == null ? null : signature.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The type that both the file name and the content type name, if any. */
    public static Optional<SupportedFileType> of(String fileName, String contentType) {
        if (fileName == null || contentType == null) {
            return Optional.empty();
        }
        String name = fileName.toLowerCase(Locale.ROOT);
        String type = baseType(contentType);
        return Arrays.stream(values())
                .filter(fileType -> fileType.extensions.stream().anyMatch(name::endsWith))
                .filter(fileType -> fileType.contentTypes.contains(type))
                .findFirst();
    }

    /** The content type files of this type are stored with. */
    public String primaryContentType() {
        return contentTypes.get(0);
    }

    /** The extension a file of this type is given when it has none. */
    public String primaryExtension() {
        return extensions.get(0);
    }

    /** Whether the file name ends with one of this type's extensions. */
    public boolean hasExtension(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return extensions.stream().anyMatch(name::endsWith);
    }

    /** The type whose extension the file name has, if any. */
    public static Optional<SupportedFileType> byExtension(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(type -> type.hasExtension(fileName)).findFirst();
    }

    /** The type that a content type names, ignoring parameters such as charset. */
    public static Optional<SupportedFileType> byContentType(String contentType) {
        if (contentType == null) {
            return Optional.empty();
        }
        String type = baseType(contentType);
        return Arrays.stream(values())
                .filter(fileType -> fileType.contentTypes.contains(type))
                .findFirst();
    }

    /**
     * Whether the first bytes of a file fit this type: the type's signature for binary files, and
     * no zero bytes for text files.
     */
    public boolean matchesContent(byte[] head) {
        if (signature != null) {
            return head.length >= signature.length
                    && Arrays.equals(head, 0, signature.length, signature, 0, signature.length);
        }
        for (byte value : head) {
            if (value == 0) {
                return false;
            }
        }
        return true;
    }

    private static String baseType(String contentType) {
        int separator = contentType.indexOf(PARAMETER_SEPARATOR);
        String base = separator < 0 ? contentType : contentType.substring(0, separator);
        return base.trim().toLowerCase(Locale.ROOT);
    }
}
