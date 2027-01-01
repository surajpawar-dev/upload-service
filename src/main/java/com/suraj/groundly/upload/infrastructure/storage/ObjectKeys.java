package com.suraj.groundly.upload.infrastructure.storage;

import com.suraj.groundly.upload.common.constants.ApplicationConstants;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Builds storage keys of the form {@code <fileId>/<safe-file-name>}. */
public final class ObjectKeys {

    private static final Pattern UNSAFE_CHARACTERS = Pattern.compile("[^a-zA-Z0-9._-]");

    private ObjectKeys() {}

    public static String of(String fileId, String fileName) {
        return fileId + ApplicationConstants.FORWARD_SLASH + safeName(fileName);
    }

    /** Keeps letters, digits, dots, dashes and underscores; everything else becomes a dash. */
    static String safeName(String fileName) {
        String normalized = Normalizer.normalize(fileName, Normalizer.Form.NFKD);
        return UNSAFE_CHARACTERS
                .matcher(normalized)
                .replaceAll(ApplicationConstants.HYPHEN)
                .toLowerCase(Locale.ROOT);
    }
}
