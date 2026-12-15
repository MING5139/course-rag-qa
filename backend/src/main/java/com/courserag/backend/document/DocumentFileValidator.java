package com.courserag.backend.document;

import com.courserag.backend.common.api.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
public class DocumentFileValidator {
    private static final String PDF_MIME = "application/pdf";
    private static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String DOC_MIME = "application/msword";
    private static final String PPT_MIME = "application/vnd.ms-powerpoint";
    private static final String OCTET_STREAM_MIME = "application/octet-stream";
    private static final byte[] OLE_SIGNATURE = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };

    private final DocumentProperties properties;

    public DocumentFileValidator(DocumentProperties properties) {
        this.properties = properties;
    }

    public ValidatedDocumentFile validate(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw invalid("不能上传空文件");
        }
        if (file.getSize() > properties.getMaxFileSizeBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "单个资料不能超过 50 MB");
        }
        String originalName = normalizedOriginalName(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        String expectedMime = switch (extension) {
            case "pdf" -> PDF_MIME;
            case "docx" -> DOCX_MIME;
            case "pptx" -> PPTX_MIME;
            case "doc" -> DOC_MIME;
            case "ppt" -> PPT_MIME;
            default -> throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "仅支持 PDF、DOC、DOCX、PPT 和 PPTX 文件");
        };
        String declaredMime = file.getContentType() == null
                ? "" : file.getContentType().split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        // Machines without a registered legacy Office MIME type send octet-stream; the signature check still applies.
        boolean legacyMimeAccepted = isLegacyOffice(extension) && OCTET_STREAM_MIME.equals(declaredMime);
        if (!expectedMime.equals(declaredMime) && !legacyMimeAccepted) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "文件 MIME 类型与扩展名不一致");
        }
        verifyContent(file, extension);
        return new ValidatedDocumentFile(originalName, extension, expectedMime);
    }

    private String normalizedOriginalName(String value) {
        if (value == null || value.isBlank()) {
            throw invalid("文件名不能为空");
        }
        String normalized = value.replace('\\', '/');
        normalized = normalized.substring(normalized.lastIndexOf('/') + 1).trim();
        if (normalized.isEmpty() || normalized.length() > 255 || normalized.chars().anyMatch(Character::isISOControl)) {
            throw invalid("文件名不符合要求");
        }
        return normalized;
    }

    private String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private boolean isLegacyOffice(String extension) {
        return extension.equals("doc") || extension.equals("ppt");
    }

    private void verifyContent(MultipartFile file, String extension) {
        try (InputStream input = file.getInputStream()) {
            byte[] header = input.readNBytes(8);
            if (extension.equals("pdf")) {
                if (!startsWith(header, new byte[]{'%', 'P', 'D', 'F', '-'})) {
                    throw invalid("文件内容与 PDF 格式不符");
                }
                return;
            }
            if (isLegacyOffice(extension)) {
                if (!startsWith(header, OLE_SIGNATURE)) {
                    throw invalid("文件内容与旧版 Office 格式不符，请另存为 .docx 或 .pptx 后上传");
                }
                return;
            }
            if (!startsWith(header, new byte[]{'P', 'K'})) {
                throw invalid("文件内容与 Office Open XML 格式不符");
            }
        } catch (IOException exception) {
            throw invalid("无法读取上传文件");
        }
        verifyZipEntries(file, extension);
    }

    private void verifyZipEntries(MultipartFile file, String extension) {
        String requiredEntry = extension.equals("docx") ? "word/document.xml" : "ppt/presentation.xml";
        Set<String> entries = new HashSet<>();
        long uncompressedBytes = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(file.getInputStream())) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.add(entry.getName());
                if (entries.size() > 10_000) {
                    throw invalid("Office 文档包含过多内部条目");
                }
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    uncompressedBytes += read;
                    if (uncompressedBytes > properties.getMaxUncompressedBytes()) {
                        throw invalid("Office 文档解压后体积过大");
                    }
                }
            }
        } catch (IOException exception) {
            throw invalid("Office 文档结构已损坏");
        }
        if (!entries.contains("[Content_Types].xml") || !entries.contains(requiredEntry)) {
            throw invalid("文件内容与扩展名声明的文档格式不符");
        }
    }

    private boolean startsWith(byte[] value, byte[] prefix) {
        return value.length >= prefix.length && Arrays.equals(prefix, Arrays.copyOf(value, prefix.length));
    }

    private ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "DOCUMENT_CONTENT_INVALID", message);
    }
}
