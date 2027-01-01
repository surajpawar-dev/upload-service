package com.suraj.groundly.upload.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LinkResolverTest {

    private final LinkResolver resolver = new LinkResolver();

    @Test
    void driveShareLinkBecomesADownloadLink() {
        ResolvedLink link =
                resolver.resolve(
                        "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOp/view?usp=sharing");
        assertThat(link.source()).isEqualTo(LinkSource.GOOGLE_DRIVE);
        assertThat(link.downloadUri())
                .hasToString("https://drive.google.com/uc?export=download&id=1AbCdEfGhIjKlMnOp");
    }

    @Test
    void driveOpenLinkWithAnIdIsUnderstood() {
        ResolvedLink link = resolver.resolve("https://drive.google.com/open?id=1AbCdEfGhIjKlMnOp");
        assertThat(link.downloadUri())
                .hasToString("https://drive.google.com/uc?export=download&id=1AbCdEfGhIjKlMnOp");
    }

    @Test
    void googleDocIsExportedAsWordAndSlidesAsPdf() {
        assertThat(
                        resolver.resolve(
                                        "https://docs.google.com/document/d/1AbCdEfGhIjKlMnOp/edit")
                                .downloadUri())
                .hasToString(
                        "https://docs.google.com/document/d/1AbCdEfGhIjKlMnOp/export?format=docx");
        assertThat(
                        resolver.resolve(
                                        "https://docs.google.com/presentation/d/1AbCdEfGhIjKlMnOp/edit#slide=id.p")
                                .downloadUri())
                .hasToString("https://docs.google.com/presentation/d/1AbCdEfGhIjKlMnOp/export/pdf");
    }

    @Test
    void sheetsAreRefusedWithAHint() {
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOp/edit"))
                .isInstanceOf(LinkImportException.class)
                .hasMessageContaining("Sheets");
    }

    @Test
    void ordinaryLinksAreKept() {
        ResolvedLink link = resolver.resolve("  https://example.com/guide.pdf ");
        assertThat(link.source()).isEqualTo(LinkSource.WEB);
        assertThat(link.downloadUri()).hasToString("https://example.com/guide.pdf");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://example.com/a.pdf",
                "file:///etc/passwd",
                "example.com/page",
                "https://user:pw@example.com/",
                "http://"
            })
    void badLinksAreRefused(String link) {
        assertThatThrownBy(() -> resolver.resolve(link)).isInstanceOf(LinkImportException.class);
    }
}
