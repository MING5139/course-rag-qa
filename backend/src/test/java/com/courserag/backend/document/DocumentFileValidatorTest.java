package com.courserag.backend.document;

import com.courserag.backend.common.api.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentFileValidatorTest {
    private DocumentProperties properties;
    private DocumentFileValidator validator;

    @BeforeEach
    void setUp() {
        properties = new DocumentProperties();
        validator = new DocumentFileValidator(properties);
    }

    @Test
    void acceptsPdfDocxAndPptxAndRemovesClientPath() throws Exception {
        ValidatedDocumentFile pdf = validator.validate(file("../../chapter.pdf",
                "application/pdf", "%PDF-1.7 content".getBytes(StandardCharsets.UTF_8)));
        ValidatedDocumentFile docx = validator.validate(file("chapter.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                officeZip("word/document.xml")));
        ValidatedDocumentFile pptx = validator.validate(file("slides.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                officeZip("ppt/presentation.xml")));

        assertThat(pdf.originalName()).isEqualTo("chapter.pdf");
        assertThat(docx.extension()).isEqualTo("docx");
        assertThat(pptx.extension()).isEqualTo("pptx");
    }

    @Test
    void acceptsLegacyDocAndPptWithOleSignature() {
        ValidatedDocumentFile doc = validator.validate(file("chapter.doc",
                "application/msword", legacyOffice()));
        ValidatedDocumentFile ppt = validator.validate(file("slides.ppt",
                "application/vnd.ms-powerpoint", legacyOffice()));
        ValidatedDocumentFile untyped = validator.validate(file("slides.ppt",
                "application/octet-stream", legacyOffice()));

        assertThat(doc.extension()).isEqualTo("doc");
        assertThat(ppt.extension()).isEqualTo("ppt");
        assertThat(untyped.extension()).isEqualTo("ppt");
    }

    @Test
    void rejectsLegacyExtensionWithoutOleContent() throws Exception {
        assertThatThrownBy(() -> validator.validate(file("fake.doc",
                        "application/msword", officeZip("word/document.xml"))))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID");
                    assertThat(exception.getMessage()).contains("另存为");
                });
        assertThatThrownBy(() -> validator.validate(file("fake.ppt",
                        "application/vnd.ms-powerpoint", "PK-not-a-real-zip".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID"));
    }

    @Test
    void rejectsUnsupportedExtensionAndMismatchedMime() {
        assertThatThrownBy(() -> validator.validate(file("notes.txt", "text/plain", "notes".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
                    assertThat(exception.getCode()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
                });
        assertThatThrownBy(() -> validator.validate(file("chapter.pdf", "text/plain", "%PDF-1.7".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE));
    }

    @Test
    void rejectsForgedPdfAndForgedOfficeContent() throws Exception {
        assertThatThrownBy(() -> validator.validate(file("fake.pdf", "application/pdf", "not a pdf".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID"));
        assertThatThrownBy(() -> validator.validate(file("fake.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        officeZip("ppt/presentation.xml"))))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID"));
    }

    @Test
    void rejectsEmptyOversizedAndCorruptFiles() {
        properties.setMaxFileSizeBytes(4);
        assertThatThrownBy(() -> validator.validate(file("empty.pdf", "application/pdf", new byte[0])))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> validator.validate(file("large.pdf", "application/pdf", "%PDF-large".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));

        properties.setMaxFileSizeBytes(1024);
        assertThatThrownBy(() -> validator.validate(file("broken.pptx",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "PK-not-a-real-zip".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID"));
    }

    @Test
    void rejectsOfficeDocumentThatExpandsBeyondTheUncompressedLimit() throws Exception {
        properties.setMaxUncompressedBytes(64);

        assertThatThrownBy(() -> validator.validate(file("slides.pptx",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        officeZip("ppt/presentation.xml"))))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("DOCUMENT_CONTENT_INVALID"));
    }

    private MockMultipartFile file(String name, String mime, byte[] content) {
        return new MockMultipartFile("file", name, mime, content);
    }

    private byte[] legacyOffice() {
        byte[] content = new byte[32];
        System.arraycopy(new byte[]{
                (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
        }, 0, content, 0, 8);
        return content;
    }

    private byte[] officeZip(String requiredEntry) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(requiredEntry));
            zip.write("<document/>".repeat(20).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
