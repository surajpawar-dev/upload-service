package com.suraj.groundly.upload.importer;

/** Messages shown to people when a link cannot be imported. */
final class ImportMessages {

    static final String DISABLED = "Importing from links is turned off on this server";
    static final String BAD_LINK = "Paste a full link that starts with http:// or https://";
    static final String PRIVATE_HOST = "Links to private or internal addresses cannot be imported";
    static final String UNKNOWN_HOST =
            "That site could not be found. Check the link and try again.";
    static final String SHEETS_UNSUPPORTED =
            "Google Sheets can't be imported yet. Download it as a PDF and upload that instead.";
    static final String NOT_SHARED =
            "This Google file isn't shared publicly. Share it as 'Anyone with the link' and try"
                    + " again.";
    static final String TOO_MANY_REDIRECTS = "That link redirects too many times";
    static final String TOO_LARGE = "The file at that link is larger than %d MB";
    static final String EMPTY = "The link returned an empty file";
    static final String STATUS = "The site answered with status %d";
    static final String UNREACHABLE = "The site could not be reached. Try again in a moment.";
    static final String TIMED_OUT = "The site took too long to answer";
    static final String UNSUPPORTED =
            "That link isn't a PDF, Word file, text, Markdown or web page, so it can't be"
                    + " imported";

    private ImportMessages() {}
}
