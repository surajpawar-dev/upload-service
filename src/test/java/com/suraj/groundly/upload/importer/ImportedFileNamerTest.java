package com.suraj.groundly.upload.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.suraj.groundly.upload.common.enums.SupportedFileType;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ImportedFileNamerTest {

    private final ImportedFileNamer namer = new ImportedFileNamer();

    private static FetchedFile file(String body, String type, String disposition, String uri) {
        return new FetchedFile(
                body.getBytes(StandardCharsets.UTF_8), type, disposition, URI.create(uri));
    }

    @Test
    void aWebPageIsNamedAfterItsTitle() {
        ImportedFileNamer.NamedFile named =
                namer.name(
                        file(
                                "<!doctype html><html><head><title>Refund &amp; returns | Shop</title></head></html>",
                                "text/html; charset=utf-8",
                                null,
                                "https://shop.example.com/help/"),
                        null);
        assertThat(named.type()).isEqualTo(SupportedFileType.HTML);
        assertThat(named.fileName()).isEqualTo("Refund & returns Shop.html");
        assertThat(named.title()).isEqualTo("Refund & returns | Shop");
        assertThat(named.contentType()).isEqualTo("text/html");
    }

    @Test
    void theSitesFileNameIsUsedForAPdf() {
        ImportedFileNamer.NamedFile named =
                namer.name(
                        file(
                                "%PDF-1.7 ...",
                                "application/pdf",
                                "Q4 report.pdf",
                                "https://drive.google.com/uc?id=1"),
                        "");
        assertThat(named.fileName()).isEqualTo("Q4 report.pdf");
        assertThat(named.title()).isEqualTo("Q4 report");
    }

    @Test
    void aGivenTitleWins() {
        ImportedFileNamer.NamedFile named =
                namer.name(
                        file(
                                "%PDF-1.7",
                                "application/pdf", null, "https://example.com/files/a%20b.pdf"),
                        "Handbook");
        assertThat(named.fileName()).isEqualTo("a b.pdf");
        assertThat(named.title()).isEqualTo("Handbook");
    }

    @Test
    void aBinaryDownloadIsRecognisedByItsFirstBytes() {
        ImportedFileNamer.NamedFile named =
                namer.name(
                        file(
                                "%PDF-1.4 body",
                                "application/octet-stream", null, "https://example.com/download"),
                        null);
        assertThat(named.type()).isEqualTo(SupportedFileType.PDF);
        assertThat(named.fileName()).isEqualTo("download.pdf");
    }

    @Test
    void plainTextNamedMarkdownStaysMarkdown() {
        ImportedFileNamer.NamedFile named =
                namer.name(
                        file(
                                "# Notes",
                                "text/plain",
                                null,
                                "https://raw.example.com/repo/README.md"),
                        null);
        assertThat(named.type()).isEqualTo(SupportedFileType.MARKDOWN);
        assertThat(named.fileName()).isEqualTo("README.md");
    }

    @Test
    void unsupportedFilesAreRefused() {
        assertThatThrownBy(
                        () ->
                                namer.name(
                                        file(
                                                "GIF89a",
                                                "image/gif",
                                                null,
                                                "https://example.com/cat.gif"),
                                        null))
                .isInstanceOf(LinkImportException.class);
    }
}
