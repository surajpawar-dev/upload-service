package com.suraj.groundly.upload.common.enums;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SupportedFileTypeTest {

    @Test
    void theExtensionAndTheContentTypeMustNameTheSameType() {
        assertThat(SupportedFileType.of("A.PDF", "Application/PDF"))
                .contains(SupportedFileType.PDF);
        assertThat(SupportedFileType.of("notes.md", "text/plain"))
                .contains(SupportedFileType.MARKDOWN);
        assertThat(SupportedFileType.of("notes.markdown", "text/x-markdown"))
                .contains(SupportedFileType.MARKDOWN);
        assertThat(SupportedFileType.of("page.htm", "text/html;charset=UTF-8"))
                .contains(SupportedFileType.HTML);
        assertThat(SupportedFileType.of("notes.txt", "application/pdf")).isEmpty();
        assertThat(SupportedFileType.of("tool.exe", "text/plain")).isEmpty();
        assertThat(SupportedFileType.of(null, "text/plain")).isEmpty();
        assertThat(SupportedFileType.of("notes.txt", null)).isEmpty();
    }

    @Test
    void binaryTypesCheckTheirSignatureAndTextTypesRefuseZeroBytes() {
        assertThat(SupportedFileType.PDF.matchesContent(bytes("%PDF-1.7"))).isTrue();
        assertThat(SupportedFileType.PDF.matchesContent(bytes("%PD"))).isFalse();
        assertThat(SupportedFileType.DOCX.matchesContent(bytes("PK\u0003\u0004rest"))).isTrue();
        assertThat(SupportedFileType.DOCX.matchesContent(bytes("hello"))).isFalse();
        assertThat(SupportedFileType.TEXT.matchesContent(bytes("plain text"))).isTrue();
        assertThat(SupportedFileType.HTML.matchesContent(new byte[] {'<', 0})).isFalse();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }
}
